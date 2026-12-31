package dev.scriptjava;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import java.util.List;

/** What Discord sends, without what nobody needs here. What's missing is null, 0 or an empty list. */
final class DiscordData {
	/** Discord writes channel_id for channelId. */
	private static final Gson JSON = new GsonBuilder().setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES).create();

	/** Where the gateway is, see {@link DiscordGateway}. */
	record Gateway(String url, Limit sessionStartLimit) {}

	/** @param resetAfter in milliseconds */
	record Limit(int remaining, long resetAfter) {}

	/** What comes through the gateway. The names are Discord's: op says what it is, and d is what's in it. */
	record Payload(int op, JsonElement d, Long s, String t) {}

	record Hello(long heartbeatInterval) {}

	record Ready(User user, List<Server> guilds, String sessionId, String resumeGatewayUrl, Named application) {
		Ready {
			guilds = list(guilds);
		}
	}

	/** A role, a channel or an application. */
	record Named(String id, String name) {}

	/** Discord calls it a guild. */
	record Server(String id, String name, boolean unavailable, List<Named> roles, List<Named> channels, List<Named> threads) {
		Server {
			roles = list(roles);
			channels = list(channels);
			threads = list(threads);
		}
	}

	record NewRole(Named role) {}

	/** @param member only there when it's someone who's mentioned */
	record User(String id, String username, String globalName, boolean bot, Member member) {}

	/** Someone on a Discord server. */
	record Member(String nick, List<String> roles, User user) {
		Member {
			roles = list(roles);
		}
	}

	record File(String url) {}

	record Message(String id, int type, String channelId, String guildId, String webhookId, User author, Member member, String content,
			List<User> mentions, List<File> attachments) {
		Message {
			mentions = list(mentions);
			attachments = list(attachments);
		}
	}

	/** Someone used something of the bot, like a command. */
	record Interaction(String id, int type, String applicationId, String token, String channelId, String guildId, Member member, Used data) {}

	/** @param guildId only there when the command is just for one Discord server */
	record Used(String name, String guildId, List<Option> options) {
		Used {
			options = list(options);
		}
	}

	record Option(String name, JsonElement value) {}

	private DiscordData() {}

	private static <T> List<T> list(List<T> list) {
		return list == null ? List.of() : list;
	}

	static <T> T read(String json, Class<T> type) {
		return JSON.fromJson(json, type);
	}

	static <T> T read(JsonElement json, Class<T> type) {
		return JSON.fromJson(json, type);
	}
}
