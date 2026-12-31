package dev.scriptjava;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.bukkit.entity.Player;

/**
 * Sends messages to one place on Discord, like a webhook or a channel of a {@link DiscordBot}: one after the other, and not
 * faster than Discord wants.
 */
final class Discord {
	private static final Pattern WEBHOOK = Pattern.compile("https?://[^/\\s]+/api/(v\\d+/)?webhooks/\\d+/[\\w-]+(\\?[\\w=&-]*)?");
	private static final String NO_WEBHOOK = "Discord doesn't know this webhook. Maybe someone deleted it.";
	/** Discord doesn't take longer ones. */
	private static final int MOST_LETTERS = 2000;
	private static final int MOST_WAITING = 1000;
	private static final int TRIES = 3;
	private static final double SECONDS_BETWEEN_TRIES = 1;

	/** By their addresses. They're still needed when the script is gone, for what it said last. */
	private static final Map<String, Discord> WEBHOOKS = new ConcurrentHashMap<>();
	/** The threads that send something right now. */
	private static final Set<Thread> SENDERS = ConcurrentHashMap.newKeySet();

	/** Something that goes to Discord. */
	interface Item {
		/** This one and the next one together, or null when each of them has to go alone. */
		default Item with(Item next) {
			return null;
		}

		/** @throws WebException when Discord doesn't take it */
		void send() throws InterruptedException;

		/** Runs on another thread. */
		void failed(WebException error);
	}

	/** Where messages go. */
	@FunctionalInterface
	interface Place {
		/** @throws WebException when Discord doesn't take it */
		void send(JsonObject message) throws InterruptedException;
	}

	/**
	 * @param extra what's in it next to the text, like who wrote it
	 * @param instead what to write in front of the text when Discord doesn't like that. Null when nothing can be left out
	 */
	private record Message(Place place, JsonObject extra, String instead, String text, Consumer<WebException> onError) implements Item {
		@Override
		public Item with(Item next) {
			// All of them go to the same place.
			return next instanceof Message other && extra.equals(other.extra) && Objects.equals(instead, other.instead)
					&& text.length() + 1 + other.text.length() <= MOST_LETTERS
					? new Message(place, extra, instead, text + "\n" + other.text, onError) : null;
		}

		@Override
		public void send() throws InterruptedException {
			try {
				place.send(json(extra, text));
			} catch (WebException e) {
				if (e.status() != 400 || instead == null) throw e;
				// It doesn't like all names, like the ones with "discord" in it.
				String all = instead + text;
				place.send(json(new JsonObject(), all.substring(0, Math.min(all.length(), MOST_LETTERS))));
			}
		}

		private static JsonObject json(JsonObject extra, String text) {
			JsonObject json = extra.deepCopy();
			json.addProperty("content", text);
			// Nobody gets a ping, whatever players write.
			JsonObject mentions = new JsonObject();
			mentions.add("parse", new JsonArray());
			json.add("allowed_mentions", mentions);
			return json;
		}

		@Override
		public void failed(WebException error) {
			onError.accept(error);
		}
	}

	private final Deque<Item> waiting = new ArrayDeque<>();
	/** Null when there's nothing to send. */
	private Thread sender;

	/**
	 * Writes something with a webhook. Can be called on every thread, and doesn't wait.
	 *
	 * @param player who it's from, null for the server
	 * @param onError gets an error on another thread
	 */
	static void send(String webhook, Player player, String text, Consumer<WebException> onError) {
		if (!WEBHOOK.matcher(webhook).matches()) {
			// It could be a real one with a mistake in it. Whoever sees those can write to the channel.
			throw new IllegalArgumentException("That isn't a Discord webhook. Its address looks like https://discord.com/api/webhooks/123/abc");
		}
		JsonObject author = new JsonObject();
		if (player != null) {
			// Only those are known everywhere. Without accounts, or with other games, people have ids of another kind.
			boolean hasAccount = player.getUniqueId().version() == 4;
			String who = hasAccount ? player.getUniqueId().toString() : Script.urlEncode(player.getName());
			author.addProperty("username", player.getName());
			author.addProperty("avatar_url", "https://mc-heads.net/avatar/" + who);
		}
		URI address = URI.create(webhook);
		Place place = message -> deliver(Web.to(address).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(message.toString())).build(), Map.of(401, NO_WEBHOOK, 404, NO_WEBHOOK));
		WEBHOOKS.computeIfAbsent(webhook, _ -> new Discord())
				.write(place, author, player == null ? null : "**" + player.getName() + "**: ", text, onError);
	}

	/**
	 * Sends a text, in several messages when it's long. What's empty isn't sent.
	 *
	 * @param extra see {@link Message}
	 * @param instead see {@link Message}
	 * @param onError gets an error on another thread
	 */
	void write(Place place, JsonObject extra, String instead, String text, Consumer<WebException> onError) {
		List<Message> messages = split(text).stream().map(part -> new Message(place, extra, instead, part, onError)).toList();
		if (!messages.isEmpty()) add(messages);
	}

	/** Waits until everything is sent, but not longer than this. Then the rest is lost, because the server stops. */
	static void finish(Duration most) {
		long end = System.nanoTime() + most.toNanos();
		try {
			for (Thread sender : SENDERS) sender.join(Duration.ofNanos(Math.max(0, end - System.nanoTime())));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		SENDERS.forEach(Thread::interrupt);
	}

	/** At the end of a line when there's one. */
	private static List<String> split(String text) {
		List<String> parts = new ArrayList<>();
		String rest = text.strip();
		while (rest.length() > MOST_LETTERS) {
			int end = rest.lastIndexOf('\n', MOST_LETTERS);
			if (end < 0) end = Character.isHighSurrogate(rest.charAt(MOST_LETTERS - 1)) ? MOST_LETTERS - 1 : MOST_LETTERS;
			parts.add(rest.substring(0, end).strip());
			rest = rest.substring(end).strip();
		}
		parts.add(rest);
		parts.removeIf(String::isEmpty);
		return parts;
	}

	void add(List<? extends Item> items) {
		synchronized (this) {
			if (waiting.size() < MOST_WAITING) {
				waiting.addAll(items);
				if (sender == null) {
					sender = Thread.ofVirtual().unstarted(this::sendAll);
					SENDERS.add(sender);
					sender.start();
				}
				return;
			}
		}
		items.getFirst().failed(new WebException(MOST_WAITING + " messages wait for Discord already, so this one isn't sent.", 0));
	}

	private void sendAll() {
		try {
			for (Item item = next(); item != null; item = next()) {
				try {
					item.send();
				} catch (WebException e) {
					item.failed(e);
				}
			}
		} catch (InterruptedException e) {
			// The server stops, and this took too long.
		} finally {
			ended();
		}
	}

	/** Also when something unexpected went wrong, so that the next message gets a new thread. */
	private synchronized void ended() {
		if (sender == Thread.currentThread()) sender = null;
		SENDERS.remove(Thread.currentThread());
	}

	/** The next one, together with what can go along with it. Null when there's none, and then the thread ends. */
	private synchronized Item next() {
		Item next = waiting.poll();
		if (next == null) {
			sender = null;
			return null;
		}
		while (!waiting.isEmpty()) {
			Item both = next.with(waiting.peek());
			if (both == null) break;
			waiting.poll();
			next = both;
		}
		return next;
	}

	/**
	 * Asks Discord for something until that works, and waits as long as Discord wants, also for what comes next.
	 *
	 * @param problems what's wrong when Discord answers with one of these numbers
	 * @throws WebException when it doesn't work
	 */
	static void deliver(HttpRequest request, Map<Integer, String> problems) throws InterruptedException {
		for (int tries = 1; ; ) {
			HttpResponse<String> answer;
			try {
				answer = Web.send(request);
			} catch (WebException e) {
				if (tries++ == TRIES) throw e;
				sleep(SECONDS_BETWEEN_TRIES);
				continue;
			}
			int status = answer.statusCode();
			if (status < 300) {
				if (header(answer, "X-RateLimit-Remaining", 1) < 1) sleep(header(answer, "X-RateLimit-Reset-After", 0));
				return;
			}
			if (status == 429) {
				sleep(header(answer, "Retry-After", SECONDS_BETWEEN_TRIES));
			} else if (status >= 500 && tries++ < TRIES) {
				sleep(SECONDS_BETWEEN_TRIES);
			} else {
				throw new WebException(problems.getOrDefault(status, error(answer)), status);
			}
		}
	}

	/** What Discord says itself. */
	static String error(HttpResponse<String> answer) {
		return "Discord answers with error " + answer.statusCode() + ": " + Web.reason(answer.statusCode(), answer.body());
	}

	private static void sleep(double seconds) throws InterruptedException {
		Thread.sleep(Math.round(seconds * 1000));
	}

	/** @param usual what to use when it isn't there */
	private static double header(HttpResponse<?> answer, String name, double usual) {
		try {
			return answer.headers().firstValue(name).map(Double::parseDouble).orElse(usual);
		} catch (NumberFormatException e) {
			return usual;
		}
	}
}
