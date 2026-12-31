package dev.scriptjava;

import com.google.gson.JsonObject;
import dev.scriptjava.DiscordData.File;
import dev.scriptjava.DiscordData.Message;
import java.util.List;

/**
 * What someone wrote on Discord, for {@link DiscordBot#onMessage}. Put {@link Script#escape} around the name and the text before
 * you show them in the game.
 */
public final class DiscordMessage {
	private final DiscordBot bot;
	private final Message message;
	private final DiscordPerson who;
	private final String text;

	DiscordMessage(DiscordBot bot, Message message, DiscordPerson who, String text) {
		this.bot = bot;
		this.message = message;
		this.who = who;
		this.text = text;
	}

	/** Who wrote it: the name that people see on that Discord server. */
	public String name() {
		return who.name();
	}

	/** The text. When someone only sent {@link #files}, it's empty. */
	public String text() {
		return text;
	}

	/** The links of pictures and other files that came with it. */
	public List<String> files() {
		return message.attachments().stream().map(File::url).toList();
	}

	/** Discord's number for who wrote it. It stays the same when they change their name. */
	public String userId() {
		return who.id();
	}

	/** Discord's number for the channel. */
	public String channelId() {
		return message.channelId();
	}

	/** Whether who wrote it has this role on Discord. It can be the name of the role or its id. */
	public boolean hasRole(String role) {
		return who.hasRole(role);
	}

	/** Answers in the same channel. */
	public void reply(String text) {
		JsonObject answered = new JsonObject();
		answered.addProperty("message_id", message.id());
		answered.addProperty("fail_if_not_exists", false);
		JsonObject extra = new JsonObject();
		extra.add("message_reference", answered);
		// When the bot may not look at old messages, it's just a message.
		bot.write(message.channelId(), extra, "", text);
	}
}
