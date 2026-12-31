package dev.scriptjava;

/**
 * Someone used a command of a {@link DiscordBot}. Discord waits for an answer, so there always has to be one: {@code
 * use.reply("Done!")}.
 */
public final class DiscordUse {
	final ScriptRuntime script;
	private final DiscordPerson who;
	private final String channel;
	private final DiscordAnswer answer;

	DiscordUse(ScriptRuntime script, DiscordPerson who, String channel, DiscordAnswer answer) {
		this.script = script;
		this.who = who;
		this.channel = channel;
		this.answer = answer;
	}

	/** Who used it: the name that people see on that Discord server. */
	public String name() {
		return who.name();
	}

	/** Discord's number for who used it. It stays the same when they change their name. */
	public String userId() {
		return who.id();
	}

	/** Discord's number for the channel where they used it. */
	public String channelId() {
		return channel;
	}

	/** Whether they have this role on Discord. It can be the name of the role or its id. */
	public boolean hasRole(String role) {
		return who.hasRole(role);
	}

	/** Answers so that everyone in the channel sees it. This also works some minutes later, and more than once. */
	public void reply(String text) {
		answer.give(text, false, script.discordErrors());
	}

	/** Answers so that only who used the command sees it. */
	public void replyPrivately(String text) {
		answer.give(text, true, script.discordErrors());
	}
}
