# server

Console commands, the server list, websites, your own web pages, Discord and other plugins.

## run commands

<!-- search: console execute dispatch performcommand give sudo -->

`console` runs a command as the console, and `performCommand` as a player.

```java
playerCommand("starter", (player, args) -> {
	console("give " + player.getName() + " bread 16");
	player.performCommand("rules");
});
```

Don't put what a player typed into a console command. They could write something like `@a` and reach everyone.

## server list

<!-- search: motd ping multiplayer players max description -->

What people see in their list of servers.

```java
on(ServerListPingEvent.class, event -> {
	event.motd(text("<gradient:#4DCDA4:#7AA2F7>My server</gradient>"
			+ "<newline><gray>Come in!"));
	event.setMaxPlayers(event.getNumPlayers() + 1);
});
```

## websites

<!-- search: http api json download url get request rest record internet online -->

`fetch` gets text from a website. The server goes on, and your code runs when the text is there.

```java
playerCommand("wisdom", (player, args) -> {
	fetch("https://api.github.com/zen", text -> send(player, "<gray>" + escape(text)));
});
```

Many websites answer with JSON. Make a record with the parts you need, and you get that:

```java
public class RealWeather extends Script {
	record Now(double precipitation) {}
	record Weather(Now current) {}

	@Override
	public void load() {
		String website = "https://api.open-meteo.com/v1/forecast"
				+ "?latitude=52.5&longitude=13.4&current=precipitation";
		// When it rains in Berlin, it also rains here
		every(minutes(15), () -> fetch(website, Weather.class, weather -> {
			world("world").setStorm(weather.current().precipitation() > 0);
		}));
	}
}
```

The names in the record are the ones of the website. What the website leaves out is `null`, `0` or `false`. When it answers with a list, ask for `Weather[].class`. When you don't want a record, ask for `Map.class`.

If something goes wrong, the console says what. With `onError` you can do something else instead. An address can't have every character in it, so put `urlEncode` around what players typed.

```java
record Account(String id, String name) {}

playerCommand("id", "<name>", (player, args) -> {
	String name = args.text("name");
	fetch("https://api.mojang.com/users/profiles/minecraft/" + urlEncode(name), Account.class, account -> {
		send(player, "<gray>The id of " + account.name() + " is <white>" + account.id());
	}).onError(error -> {
		// Websites say 404 when there's nothing at an address
		if (error.status() == 404) send(player, "<red>Nobody has this name.");
		else send(player, "<red>Try again later.");
	});
});
```

In [steps](time.md#steps), `fetch` can wait for the answer and give it back:

```java
record Joke(String setup, String delivery) {}

playerCommand("joke", (player, args) -> steps(player, () -> {
	Joke joke = fetch("https://v2.jokeapi.dev/joke/Pun?safe-mode&type=twopart", Joke.class);
	send(player, "<yellow>" + escape(joke.setup()));
	pause(seconds(4));
	send(player, "<gold>" + escape(joke.delivery()));
}));
```

When a website wants a key, or when you want to send something to it, put the address in `request`:

```java
public class OnlineStats extends Script {
	record Stats(int players, double tps) {}

	private final String address = setting("address", "", "Where the numbers go, like https://example.com/api/stats");
	private final String key = setting("key", "", "The secret key of the website");

	@Override
	public void load() {
		if (address.isEmpty()) return;

		every(minutes(1), () -> {
			Stats stats = new Stats(Bukkit.getOnlinePlayers().size(), Bukkit.getTPS()[0]);
			fetch(request(address).header("Authorization", "Bearer " + key).post(stats), answer -> {});
		});
	}
}
```

What you give to `post` arrives as JSON, here `{"players":12,"tps":20.0}`. It can be a record, a map or a list. Text is sent like it is. There's also `put`, `patch` and `delete`, for websites that want those:

```java
public class Profiles extends Script {
	private final String website = setting("website", "", "Something like https://example.com/api/players/");

	@Override
	public void load() {
		if (website.isEmpty()) return;

		on(PlayerJoinEvent.class, event -> {
			Player player = event.getPlayer();
			WebRequest request = request(website + player.getUniqueId());
			fetch(request.put(Map.of("name", player.getName(), "online", true)), answer -> {});
		});
		on(PlayerQuitEvent.class, event -> {
			WebRequest request = request(website + event.getPlayer().getUniqueId());
			fetch(request.patch(Map.of("online", false)), answer -> {});
		});
		playerCommand("deleteprofile", (player, args) -> {
			WebRequest request = request(website + player.getUniqueId());
			fetch(request.delete(), answer -> send(player, "<gray>Your profile is gone."));
		});
	}
}
```

## your own web pages

<!-- search: website http server html rest api json endpoint webhook browser stats leaderboard port link form post listen -->

With `website` your server has a page that everyone can open in a browser. It's on the port of the game, so you don't need anything else for it.

```java
public class TopList extends Script {
	@Override
	public void load() {
		website("/top", visit -> {
			WebPage page = page("<gold>The richest players");
			for (TopPlayer top : vars.top("coins", 20)) {
				page.row(top.place() + ".", top.name(), top.value());
			}
			return page;
		});
		playerCommand("toplist", (player, args) -> {
			String address = webAddress(player, "/top");
			send(player, "<click:open_url:'" + address + "'><aqua><u>Open the list");
		});
	}
}
```

For someone who plays on `play.example.com`, this page is at `http://play.example.com:25565/top`. `webAddress` knows that for each player, so you can send them a link.

What you add to a page is below each other. All texts can have [colors](messages.md#colors) and [placeholders](messages.md#placeholders).

| You write | What it is |
|---|---|
| `page("<gold>Top")` | A new page with this title |
| `.text("Hello")` | Some text |
| `.title("More")` | A smaller title |
| `.row("Steve", 12)` | A row of a table. Numbers are on the right. |
| `.link("Map", "/map")` | A button that opens another page |
| `.picture("https://example.com/map.png")` | A picture from the web |
| `.refresh(seconds(5))` | The page shows what's new every 5 seconds. |
| `.html("<hr>")` | Your own HTML |

A part of the address can be anything. Give it a name in `<` and `>`, and `get` says what it is. When you give back `null`, there's no page:

```java
website("/", visit -> {
	WebPage page = page("<green>" + players().size() + " players are online").refresh(seconds(5));
	for (Player player : players()) {
		page.row(player, player.getWorld().getName(), player.getPing() + " ms");
	}
	return page.title("More").link("The richest players", "/top");
});

website("/player/<name>", visit -> {
	OfflinePlayer player = Bukkit.getOfflinePlayerIfCached(visit.get("name"));
	if (player == null) return null;

	return page("<aqua>" + player.getName())
			.picture("https://mc-heads.net/body/" + player.getUniqueId())
			.text("Was here for " + timeText(player.getStatistic(Statistic.PLAY_ONE_MINUTE)))
			.row("Coins", vars.of(player).getInt("coins"))
			.row("Deaths", player.getStatistic(Statistic.DEATHS));
});
```

`get` also has what's behind a `?`, like `visit.get("page")` for `/top?page=2`, and what people write in a form:

```java
website("/apply", visit -> {
	if (visit.method().equals("POST")) {
		log(visit.get("name") + " wants to build here: " + visit.get("why"));
		return page("<green>Thank you!").text("We'll have a look.");
	}
	return page("Do you want to build here?").html("""
			<form method="post">
				<p><input name="name" placeholder="Your name"></p>
				<p><textarea name="why" placeholder="Why?"></textarea></p>
				<button>Send</button>
			</form>
			""");
});
```

- Everyone can open these pages, not only players. So don't show anything that's secret.
- Put `escape` around what players wrote, like in the chat, and never use it in `.html`.
- The code runs on the server's main thread. When a lot of people want to see something, they wait, and the game goes first.
- The addresses start with `http://`, so some browsers ask first whether you really want to open them.
- Some hosts tell browsers to only use `https://` for their names, and then your pages don't open. Set `web-address` to the numbers of your server, like `203.0.113.7:25565`.
- When players join through a proxy like Velocity, set `web-port` and `web-address` in [`config.yml`](textures.md#how-players-get-it).

## data for other programs

<!-- search: website http json rest api endpoint webhook receive send listen server curl secret key token vote tebex -->

A [page](#your-own-web-pages) can also give back a record, a list or a map. That becomes JSON, here `{"players":12,"tps":20.0}`:

```java
record Online(int players, double tps) {}

website("/api/online", visit -> new Online(players().size(), Bukkit.getTPS()[0]));
```

Programs can also send something to your server. Let them send a secret key too, because everyone else can find this address as well:

```java
public class Votes extends Script {
	record Vote(String player) {}

	private final String key = setting("key", "", "Who sends a vote has to know this");

	@Override
	public void load() {
		if (key.isEmpty()) return;

		website("/api/vote", visit -> {
			if (!key.equals(visit.header("Authorization"))) return null;

			Vote vote = visit.body(Vote.class);
			broadcast("<yellow>" + escape(vote.player()) + " <gold>voted for this server!");
			return "Thank you!";
		});
	}
}
```

This is how a program sends one: `curl http://play.example.com:25565/api/vote -H "Authorization: the key" -d "{\"player\":\"Steve\"}"`. `visit.body()` without a type is the text that it sent. When you give back text, that's shown like it is.

## discord

<!-- search: webhook chat bridge bot message channel log relay ping integration -->

In the settings of a channel on Discord there's "Integrations". Make a webhook there and copy its address. With that, `discord` can write in the channel.

```java
public class DiscordChat extends Script {
	private final String webhook = setting("webhook", "", "The address of the webhook on Discord");

	@Override
	public void load() {
		if (webhook.isEmpty()) return;

		on(AsyncChatEvent.class, EventPriority.MONITOR, event -> {
			if (event.isCancelled()) return;
			discord(webhook, event.getPlayer(), plain(event.message()));
		});
		on(PlayerJoinEvent.class, event -> discord(webhook, plain(event.joinMessage())));
		on(PlayerQuitEvent.class, event -> discord(webhook, plain(event.quitMessage())));
		on(PlayerDeathEvent.class, event -> discord(webhook, plain(event.deathMessage())));
	}

	@Override
	public void unload() {
		if (Bukkit.isStopping() && !webhook.isEmpty()) discord(webhook, "**The server is offline.**");
	}
}
```

Put the address in `settings/DiscordChat.yml`, and it starts. Whoever has the address can write in the channel, so don't show it to others.

For a box with a title and a color, send what Discord calls an embed with [`request`](#websites):

```java
public class Suggestions extends Script {
	private final String webhook = setting("webhook", "", "The address of the webhook on Discord");

	@Override
	public void load() {
		if (webhook.isEmpty()) return;

		playerCommand("suggest", "<idea...>", (player, args) -> {
			Map<String, Object> box = Map.of(
					"title", "An idea of " + player.getName(),
					"description", args.text("idea"),
					"color", 0x4DCDA4);
			fetch(request(webhook).post(Map.of("embeds", List.of(box))), answer -> {
				send(player, "<green>Thanks for your idea!");
			});
		});
	}
}
```

- With a player in it, it looks like that player wrote it there, with their name and head. The picture comes from [mc-heads.net](https://mc-heads.net).
- Discord's own styles work, like `**bold**`. Nobody gets a ping, whatever players write.
- The server doesn't wait for Discord. When there are a lot of messages, some of them go together in one.

This only goes one way. To get messages from Discord to the server, you need a bot.

## other servers

<!-- search: network bungeecord velocity proxy lobby hub connect transfer server portal send player -->

On a network, `sendToServer` sends a player to another server. The name is the one that it has in the config of your proxy, for example Velocity.

```java
playerCommand("hub", (player, args) -> sendToServer(player, "lobby"));

// A portal
Location place = new Location(world("world"), 100, 64, 100);
area(place, 2).onEnter(player -> sendToServer(player, "survival"));
```

Without a proxy, players can go to every server that has `accepts-transfers=true` in its `server.properties`:

```java
playerCommand("friends", (player, args) -> player.transfer("play.example.com", 25565));
```

## plugin

<!-- search: namespacedkey plugin javaplugin listener scheduler chunk ticket hide -->

Some of Bukkit's methods want to know which plugin is asking. Give them `plugin()`. Clean up in `unload()` what you do that way, because script.java doesn't know about it.

```java
public class KeepLoaded extends Script {
	@Override
	public void load() {
		// Keeps farms running in this chunk while nobody's there
		world("world").addPluginChunkTicket(0, 0, plugin());
	}

	@Override
	public void unload() {
		world("world").removePluginChunkTicket(0, 0, plugin());
	}
}
```

For events and timers, use `on`, `later`, `every` and `repeat` instead of Bukkit's own way. Those do stop by themselves.

## other plugins

<!-- search: api depend luckperms vault worldguard placeholderapi hook library -->

You can use the classes of every plugin on the server. Import them like others. This one needs [LuckPerms](https://luckperms.net).

```java
import net.luckperms.api.LuckPermsProvider;

public class Rank extends Script {
	@Override
	public void load() {
		playerCommand("rank", (player, args) -> {
			String rank = LuckPermsProvider.get().getUserManager()
					.getUser(player.getUniqueId()).getPrimaryGroup();
			send(player, "<gray>Your rank is <gold>" + rank);
		});
	}
}
```

Without that plugin the script doesn't load. The other scripts still do.

For code that isn't a plugin, there are [libraries](script.md#libraries).
