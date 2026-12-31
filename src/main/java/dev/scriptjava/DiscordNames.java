package dev.scriptjava;

import com.google.gson.JsonElement;
import dev.scriptjava.DiscordData.Member;
import dev.scriptjava.DiscordData.Message;
import dev.scriptjava.DiscordData.Named;
import dev.scriptjava.DiscordData.NewRole;
import dev.scriptjava.DiscordData.Ready;
import dev.scriptjava.DiscordData.Server;
import dev.scriptjava.DiscordData.User;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Knows what the things on Discord are called. In messages there are only their ids, and the names come once when the bot
 * connects. Only for the thread of the connection.
 */
final class DiscordNames {
	/** Like &lt;@123>, &lt;@&amp;123>, &lt;#123>, &lt;:smile:123> and &lt;/players:123>. */
	private static final Pattern SPECIAL = Pattern.compile("<(?:(?<kind>@!?|@&|#)(?<id>\\d+)|a?(?<emoji>:\\w+:)\\d+|(?<command>/[^:<>]+):\\d+)>");

	/** Where the bot is, by id. */
	private final Map<String, String> servers = new HashMap<>();
	/** Of roles and channels, by id. */
	private final Map<String, String> names = new HashMap<>();

	void learn(String type, JsonElement data) {
		switch (type) {
			case "READY" -> {
				servers.clear();
				for (Server server : DiscordData.read(data, Ready.class).guilds()) servers.put(server.id(), "?");
			}
			case "GUILD_CREATE" -> {
				Server server = DiscordData.read(data, Server.class);
				servers.put(server.id(), server.name());
				for (List<Named> some : List.of(server.roles(), server.channels(), server.threads())) some.forEach(this::learn);
			}
			case "GUILD_DELETE" -> {
				Server server = DiscordData.read(data, Server.class);
				// Otherwise it's only broken for a while.
				if (!server.unavailable()) servers.remove(server.id());
			}
			case "GUILD_ROLE_CREATE", "GUILD_ROLE_UPDATE" -> learn(DiscordData.read(data, NewRole.class).role());
			case "CHANNEL_CREATE", "CHANNEL_UPDATE", "THREAD_CREATE", "THREAD_UPDATE" -> learn(DiscordData.read(data, Named.class));
			default -> {}
		}
	}

	private void learn(Named thing) {
		names.put(thing.id(), thing.name());
	}

	/**
	 * @param server where they are
	 * @param whenNamesAreMissing see {@link DiscordPerson}
	 */
	DiscordPerson person(User user, Member member, String server, Runnable whenNamesAreMissing) {
		Set<String> roles = new HashSet<>(member == null ? List.of() : member.roles());
		// Everyone can add most bots to a Discord server of their own too, and call the roles there like they want.
		boolean isTheOnlyOne = servers.keySet().equals(Collections.singleton(server));
		if (isTheOnlyOne) {
			for (String role : List.copyOf(roles)) if (names.containsKey(role)) roles.add(DiscordPerson.named(names.get(role)));
		}
		return new DiscordPerson(user.id(), clean(name(user, member)), roles, isTheOnlyOne ? () -> {} : whenNamesAreMissing);
	}

	/** @param member null when it isn't known */
	private static String name(User user, Member member) {
		if (member != null && member.nick() != null) return member.nick();
		return user.globalName() != null ? user.globalName() : user.username();
	}

	/** What people see, without colors and pictures. */
	String text(Message message) {
		Map<String, String> mentioned = new HashMap<>();
		for (User user : message.mentions()) mentioned.put(user.id(), name(user, user.member()));
		return clean(SPECIAL.matcher(message.content()).replaceAll(found -> Matcher.quoteReplacement(shown(found, mentioned))));
	}

	private String shown(MatchResult found, Map<String, String> mentioned) {
		if (found.group("emoji") != null) return found.group("emoji");
		if (found.group("command") != null) return found.group("command");
		String kind = found.group("kind").substring(0, 1);
		String id = found.group("id");
		String name = mentioned.getOrDefault(id, names.get(id));
		return name == null ? found.group() : kind + name;
	}

	/** In the game nobody can type a &sect;, because that would make colors. */
	static String clean(String text) {
		return text.replace("§", "");
	}
}
