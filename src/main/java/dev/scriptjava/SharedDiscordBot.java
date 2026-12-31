package dev.scriptjava;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.scriptjava.DiscordData.Interaction;
import dev.scriptjava.DiscordData.Message;
import dev.scriptjava.DiscordData.Ready;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/** One bot on Discord, with everything that the scripts share that use it. Each of them has a {@link DiscordBot} for it. */
final class SharedDiscordBot {
	static final String PORTAL = "https://discord.com/developers/applications";
	static final String WRONG_TOKEN = "Discord doesn't know the token of this bot. Make a new one with \"Reset Token\" on the page \"Bot\" at "
			+ PORTAL + ".";
	static final String NO_MESSAGES = "This bot may not read messages yet. Turn on \"Message Content Intent\" on the page \"Bot\" at " + PORTAL
			+ ", then reload the script.";
	/** To see channels, to write there, and to answer someone. */
	private static final int PERMISSIONS = 1 << 10 | 1 << 11 | 1 << 16;

	private static final int NORMAL_MESSAGE = 0;
	private static final int ANSWER = 19;
	private static final int COMMAND = 2;
	/** Discord waits 3 seconds, and the way there takes a moment too. */
	private static final double SECONDS_UNTIL_LATE = 1.5;
	private static final int MOST_STATUS_LETTERS = 128;
	/** Discord allows 5 changes in 20 seconds. */
	private static final long STATUS_TICKS = Script.seconds(5);
	private static final long COMMAND_TICKS = Script.seconds(2);

	private final DiscordBots all;
	/** Whoever has it can do everything that the bot can, so it's only in requests to Discord. */
	final String token;
	final DiscordGateway gateway;
	/** The threads of the connection and of the chat look at it too. */
	private final List<DiscordBot> users = new CopyOnWriteArrayList<>();
	private final DiscordNames names = new DiscordNames();
	/** By their ids. */
	private final Map<String, Discord> channels = new ConcurrentHashMap<>();
	private final Discord commands = new Discord();
	/** The commands that Discord has from us, in JSON. Null when it never got any. */
	private volatile String toldCommands;
	private volatile String status = "";
	private volatile boolean statusWaits;
	/** Null until it's online for the first time. */
	private volatile Ready me;
	private boolean explainedRoles;

	SharedDiscordBot(DiscordBots all, String token) {
		this.all = all;
		this.token = token;
		gateway = new DiscordGateway(this, all.second);
	}

	DiscordBot add(ScriptRuntime script) {
		for (DiscordBot bot : users) if (bot.script == script) return bot;
		DiscordBot added = new DiscordBot(script, this);
		users.add(added);
		// Only when its load() is done, it's known what it wants to hear.
		all.platform.runLater(1, () -> {
			if (!isUnused()) gateway.open();
		});
		return added;
	}

	/** @return whether the script used it */
	boolean remove(ScriptRuntime script) {
		boolean didUse = users.removeIf(bot -> bot.script == script);
		if (didUse) commandsChanged();
		return didUse;
	}

	boolean isUnused() {
		return users.isEmpty();
	}

	boolean isUsedBy(ScriptRuntime script) {
		return users.stream().anyMatch(bot -> bot.script == script);
	}

	/** For /script info. */
	String shownName() {
		return gateway.isOnline() ? me.user().username() : "one that isn't online";
	}

	/** Can be called on every thread. */
	HttpRequest request(String method, String path, Object json) {
		// Discord wants to know which program this is, and in this form.
		HttpRequest.Builder request = Web.to(URI.create(all.address + path)).header("Authorization", "Bot " + token)
				.setHeader("User-Agent", "DiscordBot (https://github.com/grass06/script.java, " + all.platform.ownVersion() + ")");
		if (json == null) return request.method(method, BodyPublishers.noBody()).build();
		return request.header("Content-Type", "application/json").method(method, BodyPublishers.ofString(Web.json(json))).build();
	}

	/** See {@link Discord#write}. */
	void write(String channel, JsonObject extra, String instead, String text, Consumer<WebException> onError) {
		String problem = "The bot can't write in the channel " + channel
				+ ". Maybe the id is wrong, or the bot isn't on that Discord server, or it may not see the channel or write there.";
		channels.computeIfAbsent(channel, _ -> new Discord()).write(message -> Discord.deliver(
				request("POST", "/channels/" + channel + "/messages", message), Map.of(401, WRONG_TOKEN, 403, problem, 404, problem)),
				extra, instead, text, onError);
	}

	/** What Discord should tell the bot. */
	int hears() {
		return DiscordGateway.SERVERS | (users.stream().anyMatch(DiscordBot::reads) ? DiscordGateway.MESSAGES : 0);
	}

	String status() {
		return status;
	}

	void setStatus(String text) {
		status = text.length() <= MOST_STATUS_LETTERS ? text : text.substring(0, MOST_STATUS_LETTERS);
		if (statusWaits) return;
		statusWaits = true;
		all.platform.runLater(STATUS_TICKS, () -> {
			statusWaits = false;
			gateway.change();
		});
	}

	/** Runs on the thread of the connection. */
	void heard(String type, JsonElement data) {
		names.learn(type, data);
		switch (type) {
			case "READY" -> online(DiscordData.read(data, Ready.class));
			case "MESSAGE_CREATE" -> written(DiscordData.read(data, Message.class));
			case "INTERACTION_CREATE" -> used(DiscordData.read(data, Interaction.class));
			default -> {}
		}
	}

	private void online(Ready ready) {
		boolean isFirst = me == null;
		me = ready;
		all.platform.runSync(this::tellCommands);
		if (!isFirst) return;
		String name = "The bot " + ready.user().username();
		String text = !ready.guilds().isEmpty() ? name + " is online on Discord." : name + " isn't on a Discord server yet. Open this link to add it: "
				+ "https://discord.com/oauth2/authorize?client_id=" + ready.application().id() + "&scope=bot&permissions=" + PERMISSIONS;
		all.platform.runSync(() -> log(Level.INFO, text, null));
	}

	private void written(Message message) {
		// What scripts write comes back too, and they would answer themselves forever.
		if (message.author().bot() || message.webhookId() != null) return;
		// The others are from Discord itself, for example when someone is new.
		if (message.type() != NORMAL_MESSAGE && message.type() != ANSWER) return;
		String text = names.text(message);
		if (text.isBlank() && message.attachments().isEmpty()) return;
		DiscordPerson who = names.person(message.author(), message.member(), message.guildId(), this::explainRoles);
		// By then a script can have a new version.
		all.platform.runSync(() -> users.forEach(bot -> bot.heard(message, who, text)));
	}

	private void used(Interaction use) {
		if (use.type() != COMMAND || use.member() == null) return;
		// Another program can use the same bot, and answers its own ones. Scripts don't have any for only one Discord server.
		if (use.data().guildId() != null || toldCommands == null && users.stream().allMatch(bot -> bot.commands.isEmpty())) return;
		DiscordPerson who = names.person(use.member().user(), use.member(), use.guildId(), this::explainRoles);
		DiscordAnswer answer = new DiscordAnswer(this, use, Math.round(SECONDS_UNTIL_LATE * all.second));
		all.platform.runSync(() -> run(use, who, answer));
	}

	private void run(Interaction use, DiscordPerson who, DiscordAnswer answer) {
		for (DiscordBot bot : users) {
			for (DiscordCommand command : bot.commands) {
				if (!command.name.equals(use.data().name())) continue;
				command.run(new DiscordUse(bot.script, who, use.channelId(), answer), use.data().options());
				return;
			}
		}
		answer.give(Script.plain(Texts.WENT_WRONG.with("command", "/" + use.data().name())), true, _ -> {});
	}

	/** @throws IllegalStateException when there's one with this name already */
	void check(DiscordCommand added) {
		for (DiscordBot bot : users) {
			for (DiscordCommand command : bot.commands) {
				if (command.name.equals(added.name)) {
					throw new IllegalStateException("This bot has a command /" + added.name + " already, from the script " + bot.script.name() + ".");
				}
			}
		}
	}

	/** Waits a moment, because a script that loads again takes its commands away and brings them back. */
	void commandsChanged() {
		all.platform.runLater(COMMAND_TICKS, this::tellCommands);
	}

	private void tellCommands() {
		// It comes back here when it's online.
		if (me == null) return;
		List<Map<String, Object>> now = users.stream().flatMap(bot -> bot.commands.stream()).map(DiscordCommand::json).toList();
		String json = Web.json(now);
		// Without this, the commands of another program for the same bot would go away.
		if (json.equals(toldCommands) || toldCommands == null && now.isEmpty()) return;
		toldCommands = json;
		commands.add(List.of(new Discord.Item() {
			@Override
			public void send() throws InterruptedException {
				Discord.deliver(request("PUT", "/applications/" + me.application().id() + "/commands", now), Map.of(401, WRONG_TOKEN));
			}

			@Override
			public void failed(WebException error) {
				// So that the next change sends all of them again.
				toldCommands = "";
				complain("Discord doesn't take the commands of this bot. " + error.getMessage());
			}
		}));
	}

	/** When a script asks for a role by its name, see {@link DiscordNames#person}. */
	private void explainRoles() {
		if (explainedRoles) return;
		explainedRoles = true;
		complain("This bot is on more than one Discord server, so scripts have to use the ids of roles and not their names."
				+ " Everyone can call a role like yours on a server of their own.");
	}

	/** Tells whoever can do something about it. When no script uses the bot any more, nobody has to. */
	void complain(String problem) {
		all.platform.runSync(() -> {
			if (isUnused()) return;
			log(Level.WARNING, problem, null);
			all.platform.tellAdmins(Component.text(withNames(problem), NamedTextColor.RED));
		});
	}

	void log(Level level, String text, Throwable error) {
		all.platform.log(level, withNames(text), error);
	}

	/** Which scripts it's about, like in {@link ScriptRuntime#log}. */
	private String withNames(String text) {
		return users.stream().map(bot -> bot.script.name()).collect(Collectors.joining(", ", "[", "] ")) + text;
	}
}
