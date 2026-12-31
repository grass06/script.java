package dev.scriptjava;

import com.google.gson.JsonObject;
import dev.scriptjava.DiscordData.Interaction;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * What someone hears who used a command on Discord. Discord only waits 3 seconds for the first answer. When it takes longer, it
 * gets the promise that there will be one, and shows that the bot is thinking.
 */
final class DiscordAnswer {
	private static final int TEXT = 4;
	private static final int PROMISE = 5;
	/** Only who used the command sees it. */
	private static final String FLAGS = "flags";
	private static final int PRIVATE = 64;
	private static final String TOO_LATE = "This answer comes too late for Discord."
			+ " The first one has to be there after 3 seconds, and all others within 15 minutes.";

	private enum State {
		NEW, PROMISED, ANSWERED
	}

	private final SharedDiscordBot bot;
	/** Where the first answer goes, and all others. */
	private final String first;
	private final String others;
	private final Discord queue = new Discord();
	private final CompletableFuture<Void> promise;
	/** Only for the thread that sends. */
	private State state = State.NEW;

	/** @param millis when there's no answer after this time, it promises one */
	DiscordAnswer(SharedDiscordBot bot, Interaction use, long millis) {
		this.bot = bot;
		first = "/interactions/" + use.id() + "/" + use.token() + "/callback";
		others = "/webhooks/" + use.applicationId() + "/" + use.token();
		promise = CompletableFuture.runAsync(() -> queue.add(List.of(new Promise())),
				CompletableFuture.delayedExecutor(millis, TimeUnit.MILLISECONDS));
	}

	/** @param onError gets an error on another thread */
	void give(String text, boolean isPrivate, Consumer<WebException> onError) {
		promise.cancel(false);
		JsonObject extra = new JsonObject();
		if (isPrivate) extra.addProperty(FLAGS, PRIVATE);
		queue.write(this::send, extra, null, text, onError);
	}

	private void send(JsonObject message) throws InterruptedException {
		if (state == State.NEW) {
			ask("POST", first, Map.of("type", TEXT, "data", message));
		} else if (state == State.PROMISED && message.has(FLAGS)) {
			message.remove(FLAGS);
			ask("PATCH", others + "/messages/@original", message);
		} else {
			// The promise is private, and Discord can't change that any more.
			if (state == State.PROMISED) takePromiseBack();
			ask("POST", others, message);
		}
		state = State.ANSWERED;
	}

	private void takePromiseBack() throws InterruptedException {
		try {
			ask("DELETE", others + "/messages/@original", null);
		} catch (WebException e) {
			// Then the answer takes its place, and only one person sees it. That's better than nothing.
		}
	}

	private void ask(String method, String path, Object json) throws InterruptedException {
		Discord.deliver(bot.request(method, path, json), Map.of(401, TOO_LATE, 404, TOO_LATE));
	}

	private final class Promise implements Discord.Item {
		@Override
		public void send() throws InterruptedException {
			// Both can come at the same moment.
			if (state != State.NEW) return;
			// An answer that's only for one person must never be there for all, so it's private until it's known.
			ask("POST", first, Map.of("type", PROMISE, "data", Map.of(FLAGS, PRIVATE)));
			state = State.PROMISED;
		}

		@Override
		public void failed(WebException error) {
			// The answer itself has the same problem, and then the script hears about it.
		}
	}
}
