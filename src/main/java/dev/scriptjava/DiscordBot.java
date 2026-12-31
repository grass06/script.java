package dev.scriptjava;

import com.google.gson.JsonObject;
import dev.scriptjava.DiscordData.Message;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.entity.Player;

/**
 * A bot on Discord, from {@link Script#discordBot}. It hears what people write there, writes something itself, and has commands.
 * It stays online while the script loads again, and several scripts can use the same bot.
 */
public final class DiscordBot {
	/** Someone can also copy the link of a channel. Then the last number is the one. */
	private static final Pattern CHANNEL = Pattern.compile("(?:https://\\S+/)?(\\d+)");
	/** What makes text bold and the like on Discord. */
	private static final Pattern STYLES = Pattern.compile("[\\\\*_~`|]");

	/** @param channel null for all */
	private record Listening(String channel, ThingCallback<DiscordMessage> code) {}

	final ScriptRuntime script;
	private final SharedDiscordBot shared;
	private final List<Listening> listening = new CopyOnWriteArrayList<>();
	final List<DiscordCommand> commands = new CopyOnWriteArrayList<>();

	DiscordBot(ScriptRuntime script, SharedDiscordBot shared) {
		this.script = script;
		this.shared = shared;
	}

	/**
	 * Runs code when someone writes in this channel: {@code bot.onMessage(channel, message -> broadcast(escape(message.name() + ": " +
	 * message.text())))}. What bots write is left out. On Discord you get the id of a channel with a right click on it.
	 */
	public void onMessage(String channel, ThingCallback<DiscordMessage> code) {
		listen(new Listening(channelId(channel), code));
	}

	/** Like the other one, for all channels that the bot can see. */
	public void onMessage(ThingCallback<DiscordMessage> code) {
		listen(new Listening(null, code));
	}

	private void listen(Listening added) {
		listening.add(added);
		shared.gateway.change();
	}

	/** Whether it wants to know what people write. */
	boolean reads() {
		return !listening.isEmpty();
	}

	void heard(Message message, DiscordPerson who, String text) {
		for (Listening each : listening) {
			if (each.channel != null && !each.channel.equals(message.channelId())) continue;
			script.run("discord message", () -> each.code.run(new DiscordMessage(this, message, who, text)));
		}
	}

	/** Writes something in a channel. Discord's own styles work, like {@code **bold**}, and nobody gets a ping. */
	public void send(String channel, String text) {
		write(channelId(channel), new JsonObject(), null, text);
	}

	/** Like the other one, with the name of the player in front: {@code bot.send(channel, player, "Hello")} is "<b>Steve</b>: Hello". */
	public void send(String channel, Player player, String text) {
		String id = channelId(channel);
		if (text.isBlank()) return;
		write(id, new JsonObject(), null, "**" + STYLES.matcher(player.getName()).replaceAll("\\\\$0") + "**: " + text);
	}

	/** See {@link Discord#write}. */
	void write(String channel, JsonObject extra, String instead, String text) {
		shared.write(channel, extra, instead, text, script.discordErrors());
	}

	private static String channelId(String channel) {
		Matcher id = CHANNEL.matcher(channel.strip());
		// Maybe it's the token, in the wrong place. Nobody should see that.
		if (!id.matches()) {
			throw new IllegalArgumentException("That isn't the id of a channel."
					+ " It's a long number that you get on Discord with a right click on the channel.");
		}
		return id.group(1);
	}

	/**
	 * Makes a command on Discord: {@code bot.command("players", "Who is playing now?", use -> use.reply(players().size() + "
	 * players"))}.
	 *
	 * @param about what it does. Discord shows it next to the command
	 */
	public DiscordCommand command(String name, String about, ThingCallback<DiscordUse> code) {
		return command(name, "", about, (use, _) -> code.run(use));
	}

	/**
	 * Makes a command with arguments, like {@link Script#playerCommand(String, String, PlayerArgsCallback)}: {@code
	 * bot.command("kick", "<player> [reason...]", "Kicks a player", (use, args) -> ...)}.
	 *
	 * @param about what it does. Discord shows it next to the command
	 */
	public DiscordCommand command(String name, String arguments, String about, DiscordCommandCallback code) {
		DiscordCommand added = new DiscordCommand(name, arguments, about, code);
		shared.check(added);
		commands.add(added);
		shared.commandsChanged();
		return added;
	}

	/**
	 * Changes what's below the name of the bot: {@code every(minutes(1), () -> bot.status(players().size() + " players"))}. It takes
	 * some seconds until people see it.
	 */
	public void status(String text) {
		shared.setStatus(text);
	}
}
