package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.scriptjava.FakeDiscord.Connection;
import dev.scriptjava.internal.ScriptClassLoader;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Bots on Discord. The one here only exists on this computer. */
@Timeout(30)
class DiscordBotTest extends RunningScriptTest {
	private static final int SERVERS = 1;
	private static final int SERVERS_AND_MESSAGES = 1 | 1 << 9 | 1 << 15;
	private static final String LOGIN = "/new/?v=10&encoding=json";
	private static final String RESUME = "/again/?v=10&encoding=json";
	/** How each message ends. */
	private static final String NO_PING = "\",\"allowed_mentions\":{\"parse\":[]}}";

	private final FakeSender steve = FakeSender.player("Steve");
	private FakeDiscord discord;
	/** The one of the script that started last. */
	private DiscordBot bot;
	/** What the bot said when it logged in. */
	private JsonObject login;

	@BeforeEach
	void open() throws Exception {
		discord = new FakeDiscord();
		platform.discord = discord.address();
	}

	/** Whatever happened, the token stays a secret. */
	@AfterEach
	void close() {
		platform.discordBots().close();
		Discord.finish(Duration.ofSeconds(5));
		discord.close();
		platform.tick(1);
		assertFalse((platform.logs + " " + platform.adminMessages).contains("se-cret"), "The token is in a message.");
	}

	private void startBot(Consumer<DiscordBot> code) throws Throwable {
		startBot(runtime, code);
	}

	private void startBot(ScriptRuntime runtime, Consumer<DiscordBot> code) throws Throwable {
		start(runtime, script -> {
			bot = script.discordBot(FakeDiscord.TOKEN);
			code.accept(bot);
		});
	}

	/** Another script, or a new version of the same one. */
	private ScriptRuntime script(String name) {
		return new ScriptRuntime(name, name + ".java", platform, reporter, new ScriptClassLoader(Map.of(), getClass().getClassLoader()),
				new SettingsFolder(settingsFolder).of(name));
	}

	/** Waits for something from another thread, while the server goes on. */
	private <T> T next(Queue<T> queue) throws InterruptedException {
		tickUntil(() -> !queue.isEmpty());
		return queue.remove();
	}

	private Connection logIn() throws InterruptedException {
		Connection connection = next(discord.connections);
		assertEquals(LOGIN, connection.path);
		connection.hello(60_000);
		login = next(connection.said);
		assertEquals(2, login.get("op").getAsInt());
		connection.ready("9");
		connection.happen("GUILD_CREATE", FakeDiscord.SERVER);
		return connection;
	}

	/** Lets the bot log in for the first time. */
	private Connection connect() throws InterruptedException {
		Connection connection = logIn();
		tickUntil(() -> !platform.logs.isEmpty());
		assertEquals(List.of("The bot Helper is online on Discord."), platform.logged().stream().map(text -> text.replaceFirst("^\\[.*?] ", "")).toList());
		platform.logs.clear();
		return connection;
	}

	private int intents() {
		return login.getAsJsonObject("d").get("intents").getAsInt();
	}

	private static String message(String text) {
		return message("5", text, "");
	}

	/** @param more other parts of it, with a comma in front */
	private static String message(String channel, String text, String more) {
		return "{'id': '100', 'type': 0, 'channel_id': '" + channel + "', 'guild_id': '9', 'content': '" + text
				+ "', 'author': {'id': '2', 'username': 'steve_', 'global_name': 'Steve'}, 'member': {'nick': null, 'roles': ['31']}, 'mentions': [], 'attachments': []"
				+ more + "}";
	}

	/** @param options like {@code {'name': 'player', 'type': 3, 'value': 'Steve'}} */
	private static String use(String command, String options) {
		return "{'id': '200', 'type': 2, 'application_id': '77', 'token': 'answer-me', 'channel_id': '5', 'guild_id': '9', 'member': {'nick': 'Stevie', 'roles': ['31'],"
				+ " 'user': {'id': '2', 'username': 'steve_', 'global_name': 'Steve'}}, 'data': {'id': '300', 'name': '" + command + "', 'options': [" + options + "]}}";
	}

	/** Waits until bots asked the website so often. */
	private List<String> askedUntil(int count) throws InterruptedException {
		tickUntil(() -> discord.asked().size() >= count);
		Discord.finish(Duration.ofSeconds(5));
		return discord.asked();
	}

	@Test
	void scriptsHearWhatPeopleWrite() throws Throwable {
		startBot(it -> {
			it.onMessage("5", message -> heard.add(message.name() + ": " + message.text() + " " + message.files()));
			it.onMessage(message -> heard.add(message.channelId() + " " + message.userId()));
		});
		Connection connection = connect();
		assertEquals(SERVERS_AND_MESSAGES, intents());
		assertEquals(FakeDiscord.TOKEN, login.getAsJsonObject("d").get("token").getAsString());
		connection.happen("MESSAGE_CREATE", message("Hi <red>all"));
		connection.happen("MESSAGE_CREATE", message("6", "Read them", ""));
		connection.happen("MESSAGE_CREATE", message("").replace("'attachments': []", "'attachments': [{'url': 'https://cdn.discordapp.com/a.png'}]"));
		tickUntil(() -> heard.size() >= 5);
		assertEquals(List.of("Steve: Hi <red>all []", "5 2", "6 2", "Steve:  [https://cdn.discordapp.com/a.png]", "5 2"), heard);
		assertEquals(List.of("Helper"), runtime.parts().get("Discord bots"));
	}

	@Test
	void namesAreWhatPeopleSee() throws Throwable {
		startBot(it -> it.onMessage("5", message -> heard.add(message.name() + ": " + message.text())));
		Connection connection = connect();
		connection.happen("MESSAGE_CREATE", message("Hey <@3> and <@!4>, <@&31> says: read <#6>, not <#123> <a:wave:55><:ok:56> §cnow </players:8>")
				.replace("'nick': null", "'nick': 'The §lBoss'")
				.replace("'mentions': []", "'mentions': [{'id': '3', 'username': 'alex', 'global_name': 'Alex', 'member': {'nick': 'Lexi', 'roles': []}},"
						+ " {'id': '4', 'username': 'bob', 'global_name': null}]"));
		connection.happen("CHANNEL_CREATE", "{'id': '123', 'name': 'new'}");
		connection.happen("GUILD_ROLE_CREATE", "{'guild_id': '9', 'role': {'id': '32', 'name': 'Friends'}}");
		connection.happen("MESSAGE_CREATE", message("<#123> <@&32>").replace("'global_name': 'Steve'", "'global_name': null"));
		tickUntil(() -> heard.size() >= 2);
		assertEquals(List.of("The lBoss: Hey @Lexi and @bob, @Staff says: read #rules, not <#123> :wave::ok: cnow /players", "steve_: #new @Friends"), heard);
	}

	/** Otherwise a bridge between both chats would answer itself forever. */
	@Test
	void botsAndDiscordItselfAreLeftOut() throws Throwable {
		startBot(it -> it.onMessage(message -> heard.add(message.text())));
		Connection connection = connect();
		connection.happen("MESSAGE_CREATE", message("from a bot").replace("'id': '2',", "'id': '2', 'bot': true,"));
		connection.happen("MESSAGE_CREATE", message("5", "from a webhook", ", 'webhook_id': '12'"));
		connection.happen("MESSAGE_CREATE", message("someone is new").replace("'type': 0", "'type': 7"));
		connection.happen("MESSAGE_CREATE", message(" "));
		connection.happen("MESSAGE_CREATE", message("an answer").replace("'type': 0", "'type': 19"));
		tickUntil(() -> !heard.isEmpty());
		assertEquals(List.of("an answer"), heard);
	}

	@Test
	void rolesHaveNamesAndIds() throws Throwable {
		startBot(it -> it.onMessage(message -> heard.add(message.text() + " " + message.hasRole("staff") + " " + message.hasRole("@Staff") + " "
				+ message.hasRole("31") + " " + message.hasRole("Admin") + " " + message.hasRole("32"))));
		Connection connection = connect();
		connection.happen("MESSAGE_CREATE", message("1"));
		// Everyone can add a bot to their own Discord server, and call the roles there like they want.
		connection.happen("GUILD_CREATE", "{'id': '10', 'name': 'Bad server', 'roles': [{'id': '41', 'name': 'Staff'}], 'channels': [], 'threads': []}");
		connection.happen("MESSAGE_CREATE", message("2").replace("'31'", "'41'").replace("'guild_id': '9'", "'guild_id': '10'"));
		connection.happen("MESSAGE_CREATE", message("3"));
		connection.happen("GUILD_DELETE", "{'id': '10'}");
		connection.happen("MESSAGE_CREATE", message("4"));
		tickUntil(() -> heard.size() >= 4);
		assertEquals(List.of("1 true true true false false", "2 false false false false false", "3 false false true false false", "4 true true true false false"), heard);
		assertEquals(List.of("[Test] This bot is on more than one Discord server, so scripts have to use the ids of roles and not their names."
				+ " Everyone can call a role like yours on a server of their own."), platform.logged());
	}

	@Test
	void anErrorInTheCodeOfTheScriptIsReported() throws Throwable {
		startBot(it -> it.onMessage(message -> {
			if (message.text().equals("bad")) throw new IllegalStateException("Oops");
			heard.add(message.text());
		}));
		Connection connection = connect();
		connection.happen("MESSAGE_CREATE", message("bad"));
		connection.happen("MESSAGE_CREATE", message("good"));
		tickUntil(() -> !heard.isEmpty());
		assertEquals(List.of("Error in Test.java (discord message): IllegalStateException: Oops"), platform.logged());
	}

	@Test
	void messagesKeepTheirOrderAndGoTogether() throws Throwable {
		CountDownLatch mayAnswer = new CountDownLatch(1);
		CountDownLatch asked = new CountDownLatch(1);
		discord.website.page("/api/channels/5/messages", _ -> {
			asked.countDown();
			mayAnswer.await();
			return new TestWebsite.Answer(200, "{}");
		});
		discord.website.page("/api/channels/6/messages", "{}");
		startBot(_ -> {});
		bot.send("5", "1");
		asked.await();
		bot.send("5", steve.player(), "@everyone hi");
		bot.send("https://discord.com/channels/9/5", FakeSender.player("_A_*").player(), "**hello**");
		bot.send(" 5 ", "a".repeat(1500) + "\n" + "b".repeat(600));
		bot.send("5", steve.player(), " ");
		mayAnswer.countDown();
		Discord.finish(Duration.ofSeconds(5));
		bot.send("6", "2");
		Discord.finish(Duration.ofSeconds(5));
		assertEquals(List.of("POST /channels/5/messages {\"content\":\"1" + NO_PING,
				"POST /channels/5/messages {\"content\":\"**Steve**: @everyone hi\\n**\\\\_A\\\\_\\\\***: **hello**\\n" + "a".repeat(1500) + NO_PING,
				"POST /channels/5/messages {\"content\":\"" + "b".repeat(600) + NO_PING,
				"POST /channels/6/messages {\"content\":\"2" + NO_PING), discord.asked());
		Map<String, List<String>> headers = discord.website.requests.getFirst().headers();
		assertEquals(List.of("Bot " + FakeDiscord.TOKEN), headers.get("Authorization"));
		assertEquals(List.of("DiscordBot (https://github.com/grass06/script.java, 1.5.0)"), headers.get("User-agent"));
		assertEquals(List.of(), platform.logged());
	}

	@Test
	void itWaitsWhenDiscordSaysSo() throws Throwable {
		discord.website.page("/api/channels/5/messages", _ -> discord.asked().size() == 1 ? new TestWebsite.Answer(429, "{}", "Retry-After", "0.2")
				: new TestWebsite.Answer(200, "{}", "X-RateLimit-Remaining", "0", "X-RateLimit-Reset-After", "0.2"));
		long start = System.nanoTime();
		startBot(it -> {
			it.send("5", "a".repeat(2000));
			it.send("5", "b");
		});
		assertEquals(List.of("a", "a", "b"), askedUntil(3).stream().map(text -> text.replaceAll(".*\"content\":\"(.).*", "$1")).toList());
		long millis = (System.nanoTime() - start) / 1_000_000;
		assertTrue(millis >= 400, millis + " ms");
		assertEquals(List.of(), platform.logged());
	}

	@Test
	void aChannelThatTheBotCannotUse() throws Throwable {
		discord.website.page("/api/channels/5/messages", _ -> new TestWebsite.Answer(403, "{\"message\": \"Missing Access\", \"code\": 50001}"));
		startBot(it -> it.send("5", "hi"));
		Discord.finish(Duration.ofSeconds(5));
		assertEquals(List.of("Error in Test.java (discord): WebException: The bot can't write in the channel 5. Maybe the id is wrong,"
				+ " or the bot isn't on that Discord server, or it may not see the channel or write there."), platform.logged());
		// What's wrong could be the token.
		for (String wrong : List.of("", "chat", "#chat", FakeDiscord.TOKEN)) {
			assertEquals("That isn't the id of a channel. It's a long number that you get on Discord with a right click on the channel.",
					assertThrows(IllegalArgumentException.class, () -> bot.send(wrong, "hi")).getMessage());
			assertThrows(IllegalArgumentException.class, () -> bot.send(wrong, steve.player(), "hi"));
			assertThrows(IllegalArgumentException.class, () -> bot.onMessage(wrong, _ -> {}));
		}
	}

	@Test
	void anAnswerShowsWhatItIsFor() throws Throwable {
		// The bot may not read old messages here, so it can't answer one.
		discord.website.page("/api/channels/5/messages", request -> new TestWebsite.Answer(request.text().contains("message_reference") ? 400 : 200, "{}"));
		startBot(it -> it.onMessage(message -> message.reply("Hello " + message.name())));
		connect().happen("MESSAGE_CREATE", message("hi"));
		assertEquals(List.of("POST /channels/5/messages {\"message_reference\":{\"message_id\":\"100\",\"fail_if_not_exists\":false},\"content\":\"Hello Steve" + NO_PING,
				"POST /channels/5/messages {\"content\":\"Hello Steve" + NO_PING), askedUntil(2));
		assertEquals(List.of(), platform.logged());
	}

	/** Lets bots have commands and answer them. */
	private void takeCommands() {
		discord.website.page("/api/applications/77/commands", "[]");
		discord.website.page("/api/interactions/200/answer-me/callback", _ -> FakeDiscord.DONE);
		discord.website.page("/api/webhooks/77/answer-me", "{}");
		discord.website.page("/api/webhooks/77/answer-me/messages/@original",
				request -> request.method().equals("DELETE") ? FakeDiscord.DONE : new TestWebsite.Answer(200, "{}"));
	}

	/** What the bot said about its commands. */
	private JsonElement toldCommands() throws InterruptedException {
		String told = askedUntil(1).getFirst();
		assertTrue(told.startsWith("PUT /applications/77/commands ["), told);
		discord.website.requests.clear();
		return JsonParser.parseString(told.substring(told.indexOf('[')));
	}

	/** What someone hears who used a command, like "POST first 4 private: Hello". 4 is a text, and 5 the promise that there will be one. */
	private List<String> answers() {
		return discord.asked().stream().filter(text -> text.contains("answer-me")).map(text -> {
			String[] parts = text.split(" ", 3);
			JsonObject all = parts.length < 3 ? new JsonObject() : FakeDiscord.json(parts[2]);
			JsonObject message = all.has("data") ? all.getAsJsonObject("data") : all;
			return parts[0] + " " + parts[1].replace("/interactions/200/answer-me/callback", "first").replace("/webhooks/77/answer-me", "more")
					+ (all.has("type") ? " " + all.get("type") : "") + (message.has("flags") ? " private" : "")
					+ (message.has("content") ? ": " + message.get("content").getAsString() : "");
		}).toList();
	}

	/** Takes them away, so that the next call only has new ones. */
	private List<String> answersUntil(int count) throws InterruptedException {
		tickUntil(() -> answers().size() >= count);
		Discord.finish(Duration.ofSeconds(5));
		List<String> answers = answers();
		discord.website.requests.clear();
		return answers;
	}

	@Test
	void commandsGetAnAnswer() throws Throwable {
		takeCommands();
		startBot(it -> it.command("Players", " Who is playing now? ", use -> {
			heard.add(use.name() + " " + use.userId() + " " + use.channelId() + " " + use.hasRole("Staff"));
			use.reply("Nobody");
			use.replyPrivately("But you could");
		}));
		Connection connection = connect();
		assertEquals(SERVERS, intents());
		assertEquals(JsonParser.parseString("[{'name': 'players', 'description': 'Who is playing now?', 'options': [], 'contexts': [0], 'integration_types': [0]}]"), toldCommands());
		// This one is from another program that uses the same bot.
		connection.happen("INTERACTION_CREATE", use("theirs", "").replace("'id': '300',", "'id': '300', 'guild_id': '9',"));
		connection.happen("INTERACTION_CREATE", use("players", ""));
		tickUntil(() -> discord.asked().size() >= 2);
		for (String answer : discord.asked()) assertTrue(answer.contains(NO_PING), answer);
		assertEquals(List.of("POST first 4: Nobody", "POST more private: But you could"), answersUntil(2));
		assertEquals(List.of("Stevie 2 5 true"), heard);
		assertEquals(List.of(), platform.logged());
	}

	@Test
	void argumentsAreLikeInTheGame() throws Throwable {
		takeCommands();
		platform.online.add(steve.player());
		startBot(it -> it.command("pay", "<To: player> <amount:1..64> [in:coins|gems] [why...]", "Gives money", (use, args) -> {
			assertSame(steve.player(), args.player("To"));
			use.reply(args + ", " + (args.number("amount") + 1) + " " + args.text("in", "coins") + " " + args.has("why"));
		}));
		Connection connection = connect();
		assertEquals(JsonParser.parseString("[{'name': 'pay', 'description': 'Gives money', 'contexts': [0], 'integration_types': [0], 'options': ["
				+ "{'name': 'to', 'description': 'To', 'required': true, 'type': 3},"
				+ "{'name': 'amount', 'description': 'amount', 'required': true, 'type': 4, 'min_value': 1, 'max_value': 64},"
				+ "{'name': 'in', 'description': 'in', 'required': false, 'type': 3, 'choices': [{'name': 'coins', 'value': 'coins'}, {'name': 'gems', 'value': 'gems'}]},"
				+ "{'name': 'why', 'description': 'why', 'required': false, 'type': 3}]}]"), toldCommands());
		String to = "{'name': 'to', 'type': 3, 'value': 'steve'}, ";
		connection.happen("INTERACTION_CREATE", use("pay", to + "{'name': 'amount', 'type': 4, 'value': 5}, {'name': 'why', 'type': 3, 'value': ' You are §cnice '}"));
		assertEquals(List.of("POST first 4: /pay To=Steve amount=5 why=You are cnice, 6 coins true"), answersUntil(1));
		connection.happen("INTERACTION_CREATE", use("pay", to + "{'name': 'in', 'type': 3, 'value': 'gems'}, {'name': 'amount', 'type': 4, 'value': 64}"));
		assertEquals(List.of("POST first 4: /pay To=Steve amount=64 in=gems, 65 gems false"), answersUntil(1));
		connection.happen("INTERACTION_CREATE", use("pay", to.replace("steve", "Alex") + "{'name': 'amount', 'type': 4, 'value': 5}"));
		assertEquals(List.of("POST first 4 private: Alex isn't online."), answersUntil(1));
		connection.happen("INTERACTION_CREATE", use("pay", to + "{'name': 'amount', 'type': 4, 'value': 65}"));
		assertEquals(List.of("POST first 4 private: 65 is too high, the highest is 64."), answersUntil(1));
		assertEquals(List.of(), platform.logged());
	}

	@Test
	void someCommandsAreOnlyForStaff() throws Throwable {
		takeCommands();
		startBot(it -> it.command("stop", "Stops the server", use -> use.reply("Bye")).onlyFor("Admin", "Staff"));
		Connection connection = connect();
		connection.happen("INTERACTION_CREATE", use("stop", ""));
		assertEquals(List.of("POST first 4: Bye"), answersUntil(1));
		connection.happen("INTERACTION_CREATE", use("stop", "").replace("'31'", "'32'"));
		assertEquals(List.of("POST first 4 private: You don't have permission to use /stop."), answersUntil(1));
	}

	@Test
	void aBrokenCommandSaysSo() throws Throwable {
		takeCommands();
		startBot(it -> it.command("bad", "Breaks", _ -> {
			throw new IllegalStateException("Oops");
		}));
		connect().happen("INTERACTION_CREATE", use("bad", ""));
		assertEquals(List.of("POST first 4 private: Something went wrong with /bad."), answersUntil(1));
		assertEquals(List.of("Error in Test.java (discord /bad): IllegalStateException: Oops"), platform.logged());
	}

	/** Discord only waits 3 seconds. */
	@Test
	void aSlowServerPromisesAnAnswer() throws Throwable {
		platform.discordSecond = 10;
		takeCommands();
		startBot(it -> {
			it.command("all", "For all", use -> use.reply("Hello all"));
			it.command("one", "For one", use -> use.replyPrivately("Hello you"));
		});
		Connection connection = connect();
		connection.happen("INTERACTION_CREATE", use("all", ""));
		// There are no ticks until then.
		while (answers().isEmpty()) Thread.sleep(5);
		assertEquals(List.of("POST first 5 private", "DELETE more/messages/@original", "POST more: Hello all"), answersUntil(3));
		connection.happen("INTERACTION_CREATE", use("one", ""));
		while (answers().isEmpty()) Thread.sleep(5);
		assertEquals(List.of("POST first 5 private", "PATCH more/messages/@original: Hello you"), answersUntil(2));
		assertEquals(List.of(), platform.logged());
	}

	@Test
	void anAnswerThatIsTooLate() throws Throwable {
		platform.discordSecond = 200;
		takeCommands();
		discord.website.page("/api/interactions/200/answer-me/callback", _ -> new TestWebsite.Answer(404, "{\"message\": \"Unknown interaction\", \"code\": 10062}"));
		startBot(it -> it.command("late", "Takes long", use -> use.reply("Hello")));
		connect().happen("INTERACTION_CREATE", use("late", ""));
		assertEquals(List.of("POST first 4: Hello"), answersUntil(1));
		// Now it doesn't have to promise one any more.
		Thread.sleep(400);
		assertEquals(List.of(), discord.asked());
		assertEquals(List.of("Error in Test.java (discord): WebException: This answer comes too late for Discord."
				+ " The first one has to be there after 3 seconds, and all others within 15 minutes."), platform.logged());
	}

	@Test
	void commandsThatDiscordWouldNotTake() throws Throwable {
		startBot(it -> it.command("players", "Who is playing now?", use -> use.reply("Nobody")));
		assertEquals("This bot has a command /players already, from the script Test.",
				assertThrows(IllegalStateException.class, () -> bot.command("Players", "Again", _ -> {})).getMessage());
		assertEquals("'who is here' can't be a command name. Use one word, like \"spawn\".", mistake("who is here", "", "Shows it"));
		assertEquals("'who!' can't be a command on Discord. Use up to 32 letters, numbers, - and _.", mistake("who!", "", "Shows it"));
		assertEquals("'" + "a".repeat(33) + "' can't be a command on Discord. Use up to 32 letters, numbers, - and _.", mistake("a".repeat(33), "", "Shows it"));
		assertEquals("Say what /who does, in up to 100 letters. Discord shows it next to the command.", mistake("who", "", " "));
		assertEquals("Say what /who does, in up to 100 letters. Discord shows it next to the command.", mistake("who", "", "a".repeat(101)));
		assertEquals("Can't read \"set <name>\": On Discord, everything has to be in < > or [ ], like <set>.", mistake("home", "set <name>", "Sets it"));
		assertEquals("Can't read \"<place:location>\": <place> only works in the game. Use text or a number, or player for someone who's online.",
				mistake("home", "<place:location>", "Sets it"));
		assertEquals("Can't read \"[name] <place>\": What's in [ ] has to come last.", mistake("home", "[name] <place>", "Sets it"));
	}

	private String mistake(String name, String arguments, String about) {
		return assertThrows(IllegalArgumentException.class, () -> bot.command(name, arguments, about, (_, _) -> {})).getMessage();
	}

	@Test
	void commandsGoAwayWithTheScript() throws Throwable {
		takeCommands();
		startBot(it -> it.command("players", "Who is playing now?", use -> use.reply("Nobody")));
		Connection connection = connect();
		assertEquals(1, toldCommands().getAsJsonArray().size());
		runtime.close();
		ScriptRuntime next = script("Test");
		startBot(next, it -> it.command("players", "Who is playing now?", use -> use.reply("Steve")));
		platform.tick(100);
		connection.happen("INTERACTION_CREATE", use("players", ""));
		tickUntil(() -> !answers().isEmpty());
		assertEquals(1, discord.asked().size(), "Discord knows the command already.");
		assertEquals(List.of("POST first 4: Steve"), answersUntil(1));
		next.close();
		platform.tick(40);
		assertEquals(0, toldCommands().getAsJsonArray().size());
		// The Discord of some people can still show it.
		connection.happen("INTERACTION_CREATE", use("players", ""));
		assertEquals(List.of("POST first 4 private: Something went wrong with /players."), answersUntil(1));
	}

	/** Another program can use the same bot. */
	@Test
	void withoutCommandsTheOnesOfOthersStay() throws Throwable {
		startBot(it -> it.onMessage(message -> heard.add(message.text())));
		Connection connection = connect();
		connection.happen("INTERACTION_CREATE", use("theirs", ""));
		connection.happen("MESSAGE_CREATE", message("hi"));
		tickUntil(() -> !heard.isEmpty());
		platform.tick(100);
		Discord.finish(Duration.ofSeconds(5));
		assertEquals(List.of(), discord.asked());
	}

	@Test
	void commandsThatDiscordRefuses() throws Throwable {
		discord.website.page("/api/applications/77/commands", _ -> new TestWebsite.Answer(400, "{\"message\": \"Invalid Form Body\"}"));
		startBot(it -> it.command("players", "Who is playing now?", use -> use.reply("Nobody")));
		logIn();
		tickUntil(() -> platform.logs.size() >= 2);
		String problem = "[Test] Discord doesn't take the commands of this bot. Discord answers with error 400: {\"message\": \"Invalid Form Body\"}";
		assertEquals(List.of("[Test] The bot Helper is online on Discord.", problem), platform.logged());
		assertEquals(List.of(problem), platform.adminMessages);
	}

	@Test
	void onlyTheNewestStatusIsShown() throws Throwable {
		startBot(it -> it.status("1 player"));
		Connection connection = connect();
		assertEquals("1 player", state(login.getAsJsonObject("d").getAsJsonObject("presence")));
		platform.tick(100);
		bot.status("2 players");
		platform.tick(99);
		bot.status("3 players");
		platform.tick(1);
		JsonObject change = next(connection.said);
		assertEquals(3, change.get("op").getAsInt());
		assertEquals("3 players", state(change.getAsJsonObject("d")));
		bot.status("a".repeat(200));
		platform.tick(100);
		assertEquals("a".repeat(128), state(next(connection.said).getAsJsonObject("d")));
		bot.status("");
		platform.tick(100);
		assertEquals(0, next(connection.said).getAsJsonObject("d").getAsJsonArray("activities").size());
		assertTrue(connection.said.isEmpty());
	}

	private static String state(JsonObject presence) {
		return presence.getAsJsonArray("activities").get(0).getAsJsonObject().get("state").getAsString();
	}

	/** After a short break, Discord also says what the bot missed. */
	@Test
	void aLostConnectionGoesOn() throws Throwable {
		platform.discordSecond = 10;
		startBot(it -> it.onMessage("5", message -> heard.add(message.text())));
		Connection first = connect();
		first.happen("MESSAGE_CREATE", message("before"));
		tickUntil(() -> !heard.isEmpty());
		first.breakDown();
		Connection second = next(discord.connections);
		assertEquals(RESUME, second.path);
		second.hello(60_000);
		assertEquals(JsonParser.parseString("{'op': 6, 'd': {'token': '" + FakeDiscord.TOKEN + "', 'session_id': 'session 1', 'seq': 3}}"), next(second.said));
		second.happen("MESSAGE_CREATE", message("missed"));
		second.happen("RESUMED", "{}");
		second.happen("MESSAGE_CREATE", message("after"));
		tickUntil(() -> heard.size() >= 3);
		assertEquals(List.of("before", "missed", "after"), heard);
		assertEquals(List.of(), platform.logged());
	}

	@Test
	void aMissingHeartbeatIsALostConnection() throws Throwable {
		platform.discordSecond = 10;
		startBot(it -> it.onMessage(message -> heard.add(message.text())));
		Connection connection = next(discord.connections);
		connection.hello(100);
		connection.ready("9");
		tickUntil(() -> connection.heartbeats.size() >= 3);
		assertEquals("1", List.copyOf(connection.heartbeats).getLast().toString());
		assertTrue(discord.connections.isEmpty());
		connection.answersHeartbeats = false;
		assertEquals(RESUME, next(discord.connections).path);
		tickUntil(() -> connection.isOver);
	}

	@Test
	void discordAsksForAHeartbeat() throws Throwable {
		startBot(_ -> {});
		Connection connection = connect();
		connection.say(1, "null");
		assertEquals("2", next(connection.heartbeats).toString());
	}

	/** Some sessions can go on after a problem, and for others the bot has to log in again. */
	@Test
	void discordSaysHowToComeBack() throws Throwable {
		platform.discordSecond = 10;
		startBot(it -> it.onMessage(message -> heard.add(message.text())));
		connect().say(7, "null");
		resume().close(4000);
		resume().say(9, "true");
		resume().say(9, "false");
		logIn().close(4009);
		logIn().happen("MESSAGE_CREATE", message("hi"));
		tickUntil(() -> !heard.isEmpty());
		assertEquals(List.of("hi"), heard);
		assertEquals(List.of(), platform.logged());
	}

	private Connection resume() throws InterruptedException {
		Connection connection = next(discord.connections);
		assertEquals(RESUME, connection.path);
		connection.hello(60_000);
		assertEquals(6, next(connection.said).get("op").getAsInt());
		connection.happen("RESUMED", "{}");
		return connection;
	}

	/** When a script wants to hear more than before, the bot has to log in again. */
	@Test
	void messagesOnlyComeWhenSomeoneWantsThem() throws Throwable {
		platform.discordSecond = 10;
		startBot(it -> it.status("Hello"));
		connect();
		assertEquals(SERVERS, intents());
		startBot(script("Other"), it -> it.onMessage(message -> heard.add(message.text())));
		Connection connection = logIn();
		assertEquals(SERVERS_AND_MESSAGES, intents());
		connection.happen("MESSAGE_CREATE", message("hi"));
		tickUntil(() -> !heard.isEmpty());
		assertEquals(List.of("hi"), heard);
		assertEquals(List.of(), platform.logged());
	}

	@Test
	void aWrongTokenIsSaidOnce() throws Throwable {
		platform.discordSecond = 1;
		discord.refuse(401, "{\"message\": \"401: Unauthorized\", \"code\": 0}");
		startBot(it -> it.onMessage(_ -> {}));
		tickUntil(() -> !platform.logs.isEmpty());
		bot.status("Hello");
		platform.tick(1000);
		Thread.sleep(50);
		String problem = "[Test] Discord doesn't know the token of this bot. Make a new one with \"Reset Token\" on the page \"Bot\" at https://discord.com/developers/applications.";
		assertEquals(List.of(problem), platform.logged());
		assertEquals(List.of(problem), platform.adminMessages);
		assertEquals(1, discord.tries());
		assertEquals(List.of("one that isn't online"), runtime.parts().get("Discord bots"));

		discord.letIn(999, 0);
		runtime.close();
		startBot(script("Test"), it -> it.onMessage(_ -> {}));
		Connection connection = next(discord.connections);
		connection.hello(60_000);
		next(connection.said);
		connection.close(4004);
		tickUntil(() -> platform.logs.size() >= 2);
		Thread.sleep(50);
		platform.tick(1);
		assertEquals(List.of(problem, problem), platform.logged());
		assertEquals(2, discord.tries());
	}

	@Test
	void aBotThatMayNotReadMessages() throws Throwable {
		platform.discordSecond = 1;
		startBot(it -> it.onMessage(_ -> {}));
		Connection connection = next(discord.connections);
		connection.hello(60_000);
		next(connection.said);
		connection.close(4014);
		tickUntil(() -> !platform.logs.isEmpty());
		Thread.sleep(50);
		platform.tick(1);
		assertEquals(List.of("[Test] This bot may not read messages yet. Turn on \"Message Content Intent\" on the page \"Bot\" at"
				+ " https://discord.com/developers/applications, then reload the script."), platform.logged());
		assertEquals(1, discord.tries());
		platform.logs.clear();
		runtime.close();
		startBot(script("Test"), it -> it.onMessage(_ -> {}));
		connect();
	}

	@Test
	void aLongBreakIsSaidOnce() throws Throwable {
		platform.discordSecond = 1;
		discord.refuse(502, "<html>Bad gateway</html>");
		startBot(it -> it.onMessage(_ -> {}));
		tickUntil(() -> !platform.logs.isEmpty());
		assertTrue(discord.tries() >= 7, discord.tries() + " tries");
		tickUntil(() -> discord.tries() >= 9);
		assertEquals(List.of("[Test] The bot can't connect to Discord. It keeps trying. Discord answers with error 502: it has a problem itself."), platform.logged());
		platform.logs.clear();
		discord.letIn(999, 0);
		connect();
	}

	/** Discord takes the token away when a bot logs in too often. */
	@Test
	void thereAreNoLoginsLeft() throws Throwable {
		discord.letIn(0, 300);
		startBot(it -> it.onMessage(_ -> {}));
		tickUntil(() -> !platform.logs.isEmpty());
		assertEquals(List.of("[Test] The bot logged in too often today. Discord lets it in again in 1 second."), platform.logged());
		assertTrue(discord.connections.isEmpty());
		platform.logs.clear();
		connect();
	}

	@Test
	void aNewBotGetsALinkToInviteIt() throws Throwable {
		startBot(it -> it.onMessage(_ -> {}));
		Connection connection = next(discord.connections);
		connection.hello(60_000);
		connection.ready();
		tickUntil(() -> !platform.logs.isEmpty());
		assertEquals(List.of("[Test] The bot Helper isn't on a Discord server yet. Open this link to add it:"
				+ " https://discord.com/oauth2/authorize?client_id=77&scope=bot&permissions=68608"), platform.logged());
	}

	@Test
	void aReloadKeepsTheConnection() throws Throwable {
		startBot(it -> it.onMessage("5", message -> heard.add("old " + message.text())));
		Connection connection = connect();
		runtime.close();
		platform.tick(100);
		startBot(script("Test"), it -> it.onMessage("5", message -> heard.add("new " + message.text())));
		platform.tick(1000);
		connection.happen("MESSAGE_CREATE", message("hi"));
		tickUntil(() -> !heard.isEmpty());
		assertEquals(List.of("new hi"), heard);
		assertEquals(0, connection.closedWith);
		assertEquals(1, discord.tries());
		assertEquals(List.of(), platform.logged());
	}

	@Test
	void aBotThatNobodyUsesGoesOffline() throws Throwable {
		startBot(it -> it.onMessage(_ -> {}));
		Connection connection = connect();
		runtime.close();
		platform.tick(399);
		Thread.sleep(50);
		assertFalse(connection.isOver);
		platform.tick(1);
		tickUntil(() -> connection.isOver);
		assertEquals(1000, connection.closedWith);
		startBot(script("Test"), it -> it.onMessage(_ -> {}));
		connect();
	}

	/** Async work that's halfway when the script unloads can still do this. */
	@Test
	void aScriptThatIsGoneCanOnlyWrite() throws Throwable {
		discord.website.page("/api/channels/5/messages", "{}");
		TestScript script = start(_ -> {});
		runtime.close();
		DiscordBot late = script.discordBot(FakeDiscord.TOKEN);
		late.onMessage(message -> heard.add(message.text()));
		late.send("5", "Bye");
		assertEquals(List.of("POST /channels/5/messages {\"content\":\"Bye" + NO_PING), askedUntil(1));
		platform.tick(1000);
		assertEquals(0, discord.tries());
	}

	@Test
	void twoScriptsWithOneBot() throws Throwable {
		takeCommands();
		startBot(it -> {
			it.onMessage(message -> heard.add("Test " + message.text()));
			it.command("one", "The first one", use -> use.reply("1"));
		});
		startBot(script("Other"), it -> {
			it.onMessage(message -> heard.add("Other " + message.text()));
			it.command("two", "The second one", use -> use.reply("2"));
			assertEquals("This bot has a command /one already, from the script Test.",
					assertThrows(IllegalStateException.class, () -> it.command("one", "Again", _ -> {})).getMessage());
		});
		Connection connection = connect();
		assertEquals(2, toldCommands().getAsJsonArray().size());
		connection.happen("MESSAGE_CREATE", message("a"));
		tickUntil(() -> heard.size() >= 2);
		connection.happen("INTERACTION_CREATE", use("one", ""));
		assertEquals(List.of("POST first 4: 1"), answersUntil(1));
		connection.happen("INTERACTION_CREATE", use("two", ""));
		assertEquals(List.of("POST first 4: 2"), answersUntil(1));
		runtime.close();
		platform.tick(1000);
		connection.happen("MESSAGE_CREATE", message("b"));
		tickUntil(() -> heard.size() >= 3);
		assertEquals(List.of("Test a", "Other a", "Other b"), heard);
		assertEquals(1, toldCommands().getAsJsonArray().size());
		assertEquals(List.of(), platform.logged());
	}

	@Test
	void onlyRealTokensAreTaken() throws Throwable {
		start(script -> {
			for (String wrong : List.of("", " ", "Bot " + FakeDiscord.TOKEN, FakeDiscord.TOKEN + "\n" + FakeDiscord.TOKEN)) {
				assertEquals("That isn't the token of a Discord bot. Copy it from the page \"Bot\" at https://discord.com/developers/applications.",
						assertThrows(IllegalArgumentException.class, () -> script.discordBot(wrong)).getMessage());
			}
			assertSame(script.discordBot(FakeDiscord.TOKEN), script.discordBot(" " + FakeDiscord.TOKEN + "\n"));
		});
		connect();
	}

	@Test
	void theBotGoesOfflineWhenTheServerStops() throws Throwable {
		startBot(it -> it.onMessage(_ -> {}));
		Connection connection = connect();
		long start = System.nanoTime();
		platform.discordBots().close();
		assertTrue(System.nanoTime() - start < 2_000_000_000, "Its thread is still there.");
		assertEquals(1000, connection.closedWith);
	}
}
