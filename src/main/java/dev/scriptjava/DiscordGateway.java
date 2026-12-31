package dev.scriptjava;

import dev.scriptjava.DiscordData.Gateway;
import dev.scriptjava.DiscordData.Hello;
import dev.scriptjava.DiscordData.Payload;
import dev.scriptjava.DiscordData.Ready;
import java.net.URI;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;

/**
 * The connection where Discord tells a bot what happens. It has a thread of its own, and comes back by itself when it breaks.
 * Discord then also says what the bot missed.
 */
final class DiscordGateway {
	/** What Discord tells: about the servers with their roles and channels, and with commands. */
	static final int SERVERS = 1;
	/** The messages, and what's in them. Someone has to allow the second one with a switch. */
	static final int MESSAGES = 1 << 9 | 1 << 15;

	// The kinds of what's sent, with Discord's numbers.
	private static final int EVENT = 0;
	private static final int HEARTBEAT = 1;
	private static final int LOGIN = 2;
	private static final int STATUS = 3;
	private static final int RESUME = 6;
	private static final int COME_BACK = 7;
	private static final int NO_SESSION = 9;
	private static final int HELLO = 10;
	private static final int HEARD_HEARTBEAT = 11;

	private static final long SECONDS_TO_ANSWER = 20;
	/** When it held this long, the next problem is a new one. */
	private static final long STEADY_NANOS = TimeUnit.MINUTES.toNanos(1);
	/** After a bit more than a minute. */
	private static final int MANY_FAILURES = 7;
	private static final int LONGEST_PAUSE_SECONDS = 120;

	/** In the queue when scripts want something else than before. */
	private static final Object CHANGED = new Object();

	private record Closed(int code) {}

	/** With this, Discord knows after a short break who the bot is and what it missed. */
	private record Session(String id, String address) {}

	private record Sent(int op, Object d) {}

	private record Presence(Long since, List<?> activities, String status, boolean afk) {
		/** @param text what's below the name of the bot */
		static Presence of(String text) {
			return new Presence(null, text.isEmpty() ? List.of() : List.of(Map.of("name", "Custom Status", "type", 4, "state", text)), "online", false);
		}
	}

	/** Why a connection is over. */
	private static final class Ended extends Exception {
		/** Whether someone has to change something first. */
		private final boolean forGood;

		private Ended(String why, boolean forGood) {
			super(why);
			this.forGood = forGood;
		}
	}

	private final SharedDiscordBot bot;
	/** In milliseconds. Tests don't want to wait so long. */
	private final long second;
	private Thread thread;
	/** Null when there's none. */
	private volatile Line line;

	// Only the thread itself uses the ones below.
	/** Null when it has to log in. */
	private Session session;
	/** The number of the last event. */
	private Long lastEvent;
	/** What it wanted to hear and what was below its name when it logged in, or after that. */
	private int hears;
	private String status;

	DiscordGateway(SharedDiscordBot bot, long second) {
		this.bot = bot;
		this.second = second;
	}

	/** Connects. When it's connected already, or tries to, nothing happens. */
	synchronized void open() {
		if (thread == null || !thread.isAlive()) thread = Thread.ofVirtual().name("Discord bot").start(this::stay);
	}

	/** Tells Discord what's different now. */
	void change() {
		Line now = line;
		if (now != null) now.heard.add(CHANGED);
	}

	/** The bot goes offline. */
	synchronized void close() {
		if (thread != null) thread.interrupt();
	}

	/** Waits until it's offline, but not longer than this. */
	void finish(Duration most) throws InterruptedException {
		if (thread != null) thread.join(most);
	}

	boolean isOnline() {
		Line now = line;
		return now != null && now.isLoggedIn;
	}

	private void stay() {
		try {
			for (int failures = 1; ; failures++) {
				long start = System.nanoTime();
				Ended end = new Line().listen();
				if (end.forGood) {
					session = null;
					bot.complain(end.getMessage());
					return;
				}
				if (System.nanoTime() - start > STEADY_NANOS) failures = 1;
				if (failures == MANY_FAILURES) {
					bot.complain("The bot can't connect to Discord. It keeps trying. " + end.getMessage());
					// It's too old by now, or Discord moved it.
					session = null;
				}
				Thread.sleep(pause(failures));
			}
		} catch (InterruptedException e) {
			// Nobody needs it any more.
		}
	}

	/** Longer each time, and never the same, because after a problem of Discord all bots come back. */
	private long pause(int failures) {
		double seconds = Math.min(Math.pow(2, failures - 1), LONGEST_PAUSE_SECONDS);
		return Math.round(second * seconds * (0.5 + Math.random()));
	}

	/** Where to connect. */
	private String address() throws Ended, InterruptedException {
		if (session != null) return session.address;
		HttpResponse<String> answer = Web.send(bot.request("GET", "/gateway/bot", null));
		if (answer.statusCode() == 401) throw new Ended(SharedDiscordBot.WRONG_TOKEN, true);
		if (answer.statusCode() >= 400) throw new Ended(Discord.error(answer), false);
		Gateway gateway = DiscordData.read(answer.body(), Gateway.class);
		// When a bot logs in more often than it may, Discord takes its token away.
		if (gateway.sessionStartLimit() != null && gateway.sessionStartLimit().remaining() <= 0) {
			long millis = gateway.sessionStartLimit().resetAfter();
			bot.complain("The bot logged in too often today. Discord lets it in again in " + Script.timeText(millis / 50) + ".");
			Thread.sleep(millis);
		}
		return gateway.url();
	}

	private boolean wantsToHearMore() {
		return (bot.hears() & ~hears) != 0;
	}

	/** One connection. When the next one is there, nobody listens to this one any more. */
	private final class Line implements WebSocket.Listener {
		/** What Discord said, a {@link Closed}, or {@link #CHANGED}. */
		private final BlockingQueue<Object> heard = new LinkedBlockingQueue<>();
		/** A long text comes in several parts. */
		private final StringBuilder text = new StringBuilder();
		private WebSocket socket;
		private volatile boolean isLoggedIn;
		private long nanosBetweenHeartbeats;
		/** When the next one is due. At first, Discord has to say hello until then. */
		private long nextHeartbeat;
		/** Whether Discord answered the last one. */
		private boolean isAlive;

		/** Stays here until the connection is over, and says why. */
		private Ended listen() throws InterruptedException {
			if (wantsToHearMore()) session = null;
			try {
				socket = Web.connect(URI.create(address().replaceFirst("/*$", "/?v=10&encoding=json")), this);
				nextHeartbeat = System.nanoTime() + TimeUnit.SECONDS.toNanos(SECONDS_TO_ANSWER);
				line = this;
				while (true) react(heard.poll(nextHeartbeat - System.nanoTime(), TimeUnit.NANOSECONDS));
			} catch (Ended e) {
				return e;
			} catch (RuntimeException e) {
				return new Ended(e.getMessage(), false);
			} catch (InterruptedException e) {
				if (socket != null) sayGoodbye();
				throw e;
			} finally {
				line = null;
				if (socket != null) socket.abort();
			}
		}

		/** @param thing null when it's time for a heartbeat */
		private void react(Object thing) throws Ended, InterruptedException {
			switch (thing) {
				case null -> {
					// The computers in between don't always notice that it broke.
					if (!isAlive) throw new Ended("Discord doesn't answer any more.", false);
					isAlive = false;
					nextHeartbeat = System.nanoTime() + nanosBetweenHeartbeats;
					say(HEARTBEAT, lastEvent);
				}
				case String json -> hear(DiscordData.read(json, Payload.class));
				case Closed(int code) -> throw ended(code);
				default -> changed();
			}
		}

		private void hear(Payload payload) throws Ended, InterruptedException {
			if (payload.s() != null) lastEvent = payload.s();
			switch (payload.op()) {
				case EVENT -> event(payload);
				case HEARTBEAT -> say(HEARTBEAT, lastEvent);
				case COME_BACK -> throw new Ended("Discord wants the bot to connect again.", false);
				case NO_SESSION -> {
					if (!payload.d().getAsBoolean()) session = null;
					throw new Ended("Discord wants the bot to log in again.", false);
				}
				case HELLO -> {
					nanosBetweenHeartbeats = TimeUnit.MILLISECONDS.toNanos(DiscordData.read(payload.d(), Hello.class).heartbeatInterval());
					nextHeartbeat = System.nanoTime() + Math.round(nanosBetweenHeartbeats * Math.random());
					isAlive = true;
					logIn();
				}
				case HEARD_HEARTBEAT -> isAlive = true;
				default -> {}
			}
		}

		private void logIn() throws Ended, InterruptedException {
			if (session != null) {
				say(RESUME, Map.of("token", bot.token, "session_id", session.id, "seq", lastEvent));
				return;
			}
			lastEvent = null;
			hears = bot.hears();
			status = bot.status();
			say(LOGIN, Map.of("token", bot.token, "intents", hears, "presence", Presence.of(status),
					"properties", Map.of("os", System.getProperty("os.name"), "browser", "script.java", "device", "script.java")));
		}

		private void event(Payload event) throws Ended, InterruptedException {
			if (event.t().equals("READY")) {
				Ready ready = DiscordData.read(event.d(), Ready.class);
				session = new Session(ready.sessionId(), ready.resumeGatewayUrl());
			}
			try {
				bot.heard(event.t(), event.d());
			} catch (RuntimeException e) {
				// Then only this one is lost.
				bot.log(Level.WARNING, "Can't read what Discord says (" + event.t() + ")", e);
			}
			if (event.t().equals("READY") || event.t().equals("RESUMED")) {
				isLoggedIn = true;
				changed();
			}
		}

		/** When scripts want something else now than when it logged in. */
		private void changed() throws Ended, InterruptedException {
			if (!isLoggedIn) return;
			if (wantsToHearMore()) throw new Ended("Scripts want to hear more now.", false);
			String now = bot.status();
			if (now.equals(status)) return;
			status = now;
			say(STATUS, Presence.of(now));
		}

		private Ended ended(int code) {
			return switch (code) {
				case 4004 -> new Ended(SharedDiscordBot.WRONG_TOKEN, true);
				case 4014 -> new Ended(SharedDiscordBot.NO_MESSAGES, true);
				case 4010, 4011, 4012, 4013 -> new Ended("Discord doesn't let the bot in (error " + code
						+ "). Maybe there's a newer version of script.java that works.", true);
				default -> {
					if (code == 4003 || code == 4007 || code == 4009) session = null;
					yield new Ended("Discord ended the connection (" + code + ").", false);
				}
			};
		}

		private void say(int kind, Object data) throws Ended, InterruptedException {
			try {
				socket.sendText(Web.json(new Sent(kind, data)), true).get(SECONDS_TO_ANSWER, TimeUnit.SECONDS);
			} catch (ExecutionException | TimeoutException e) {
				throw new Ended("The connection broke.", false);
			}
		}

		/** Without this, the bot would look online for some more minutes. */
		private void sayGoodbye() throws InterruptedException {
			socket.sendClose(WebSocket.NORMAL_CLOSURE, "");
			long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
			while (System.nanoTime() < end) {
				if (heard.poll(end - System.nanoTime(), TimeUnit.NANOSECONDS) instanceof Closed) return;
			}
		}

		@Override
		public CompletionStage<?> onText(WebSocket socket, CharSequence part, boolean last) {
			text.append(part);
			if (last) {
				heard.add(text.toString());
				text.setLength(0);
			}
			socket.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
			heard.add(new Closed(code));
			return null;
		}

		@Override
		public void onError(WebSocket socket, Throwable error) {
			heard.add(new Closed(0));
		}
	}
}
