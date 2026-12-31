package dev.scriptjava;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The bots on Discord that scripts use. Several scripts can have the same one. A bot stays online for a while when nobody uses
 * it, because a script that loads again wants it back right away, and Discord only lets it log in so often.
 */
final class DiscordBots {
	static final String DISCORD = "https://discord.com/api/v10";
	private static final long STAY_TICKS = Script.seconds(20);
	/** For all of them together, when the server stops. */
	private static final Duration LONGEST_GOODBYE = Duration.ofSeconds(2);

	final Platform platform;
	/** Where Discord is. In tests it's on this computer. */
	final String address;
	/** How many milliseconds a second has. Tests don't want to wait. */
	final long second;
	/** By their tokens. */
	private final Map<String, SharedDiscordBot> bots = new HashMap<>();

	DiscordBots(Platform platform, String address, long second) {
		this.platform = platform;
		this.address = address;
		this.second = second;
	}

	/** Each script has only one for the same token, however often it asks. When it's gone already, it can still write something. */
	synchronized DiscordBot add(ScriptRuntime script, String token) {
		String clean = token.strip();
		if (!clean.matches("[\\w.-]+")) {
			// It could be a real one with a mistake in it, so nobody should see it.
			throw new IllegalArgumentException("That isn't the token of a Discord bot. Copy it from the page \"Bot\" at "
					+ SharedDiscordBot.PORTAL + ".");
		}
		SharedDiscordBot bot = bots.computeIfAbsent(clean, _ -> new SharedDiscordBot(this, clean));
		return script.isRunning() ? bot.add(script) : new DiscordBot(script, bot);
	}

	synchronized void removeAll(ScriptRuntime script) {
		for (SharedDiscordBot bot : bots.values()) {
			if (bot.remove(script) && bot.isUnused()) platform.runLater(STAY_TICKS, () -> closeWhenUnused(bot));
		}
	}

	private synchronized void closeWhenUnused(SharedDiscordBot bot) {
		if (bot.isUnused() && bots.values().remove(bot)) bot.gateway.close();
	}

	/** The names of the ones that a script uses. */
	synchronized List<String> of(ScriptRuntime script) {
		return bots.values().stream().filter(bot -> bot.isUsedBy(script)).map(SharedDiscordBot::shownName).sorted().toList();
	}

	/** Takes all of them offline, because the server stops. */
	synchronized void close() {
		bots.values().forEach(bot -> bot.gateway.close());
		long end = System.nanoTime() + LONGEST_GOODBYE.toNanos();
		try {
			for (SharedDiscordBot bot : bots.values()) bot.gateway.finish(Duration.ofNanos(Math.max(0, end - System.nanoTime())));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		bots.clear();
	}
}
