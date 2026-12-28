# players

Heal, teleport and change players.

## everyone

<!-- search: loop all online players list filter staff count -->

`players()` is a list of everyone who's online. Go through it with `for`, or pick some of them with a filter.

```java
command("healall", (sender, args) -> {
	for (Player player : players()) player.heal(20);
	broadcast("<green>Everyone was healed.");
}).permission("my.healall");

command("staff", (sender, args) -> {
	List<String> staff = players().stream()
			.filter(player -> player.hasPermission("my.staff"))
			.map(Player::getName)
			.toList();
	send(sender, "<gray>Staff online: <white>" + String.join(", ", staff));
});
```

## change

<!-- search: health food hunger gamemode level xp fly speed fire reset walk -->

A few of the many things you can set on a player.

```java
playerCommand("reset", (player, args) -> {
	player.setGameMode(GameMode.SURVIVAL);
	player.heal(20);
	player.setFoodLevel(20);
	player.setLevel(0);
	player.setExp(0);
	player.setFireTicks(0);
	player.setAllowFlight(false);
	player.setWalkSpeed(0.2f); // The normal speed
	player.clearActivePotionEffects();
	player.getInventory().clear();
}).permission("my.reset");
```

## skins

<!-- search: skin disguise look like someone else outfit uniform costume team nick hide identity -->

`skin` gives a player the skin of any Minecraft account, and everyone sees it. `resetSkin` gives them their own one back. That also happens when they join again, or when the script reloads.

```java
playerCommand("skin", "<name>", (player, args) -> skin(player, args.text("name"))).cooldown(seconds(30));
playerCommand("ownskin", (player, args) -> resetSkin(player));
```

Together with a [name tag](messages.md#name-tag), someone can look like a monster for a while:

```java
// Whoever is killed by a zombie becomes one
on(PlayerRespawnEvent.class, event -> {
	Player player = event.getPlayer();
	EntityDamageEvent last = player.getLastDamageCause();
	if (!(last instanceof EntityDamageByEntityEvent attack) || !(attack.getDamager() instanceof Zombie)) return;
	skin(player, "MHF_Zombie");
	nameTag(player, "<dark_green>Zombie <name>");
	later(minutes(2), () -> {
		resetSkin(player);
		resetNameTag(player);
	});
});
```

## teleport

<!-- search: tp location spawn nether world coordinates teleportasync up -->

A `Location` is a place in a world. `add` moves it.

```java
playerCommand("up", (player, args) -> {
	player.teleport(player.getLocation().add(0, 10, 0));
});

playerCommand("corner", (player, args) -> {
	// World, x, y and z, then where they look: 0 is south, 90 is west
	player.teleport(new Location(world("world"), 0.5, 100, 0.5, 90, 0));
});
```

For places far away, `teleportAsync` is better. It loads the place first, so the server doesn't have to wait for that.

```java
playerCommand("nether", (player, args) -> {
	player.teleportAsync(world("world_nether").getSpawnLocation());
});
```

## standing still

<!-- search: stand still delay move countdown teleport wait warmup moved cancel seconds combat -->

Players shouldn't get away from a fight with a teleport. `standStill` makes them wait first. It counts down above their items, and when they walk away or get hurt, the code doesn't run.

```java
playerCommand("setbase", (player, args) -> {
	vars.of(player).set("base", player.getLocation());
	send(player, "<green>This is your base now.");
});

playerCommand("base", (player, args) -> {
	Location base = vars.of(player).getLocation("base");
	if (base == null) send(player, "<red>Use /setbase first.");
	else standStill(player, seconds(3), user -> user.teleportAsync(base));
});
```

In [steps](time.md#steps) it says whether they did.

```java
playerCommand("rest", (player, args) -> steps(player, () -> {
	if (standStill(player, seconds(5))) player.heal(20);
	else send(player, "<red>That didn't work. Try it somewhere safe.");
}));
```

One step to the side is fine, more than that isn't. What players read there is in [`texts.yml`](start.md#your-own-language).

## sitting

<!-- search: sit chair stairs slab seat bench sofa couch furniture ride down stand up relax -->

`sit` lets a player sit on a block. On stairs and on [a chair of your own](blocks.md#blocks-with-3d-models) they look to the front. They get up with the key for sneaking, and are back where they stood before.

```java
// A click on stairs, with nothing in the hand
on(PlayerInteractEvent.class, event -> {
	if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND || event.hasItem()) return;
	Block block = event.getClickedBlock();
	if (Tag.STAIRS.isTagged(block.getType())) sit(event.getPlayer(), block);
});

// On the ground, right where they are
playerCommand("sitdown", (player, args) -> sit(player));
```

There's only room for one player on a block. When the seat should be higher or lower, say how far it is above the bottom of the block: `sit(player, block, 0.3)`.

`player.leaveVehicle()` lets them get up. [`scripts/Sit.java`](scripts.md#sitjava) also has slabs in it, and a `/sit` command.

## cutscene

<!-- search: camera view fly path film movie intro cinematic trailer spectator spectate look around show places tour animation -->

`cutscene` lets a player's view fly along places, like in a film. Afterwards they're back where they were. This one flies around a statue for 10 seconds:

```java
playerCommand("statue", (player, args) -> {
	Location statue = new Location(world("world"), 100, 80, -20);
	cutscene(player, seconds(10), circle(statue, 12, 20))
			.lookAt(statue)
			.canSkip()
			.onEnd(() -> send(player, "<gold>He built this town a long time ago."));
	actionBar(player, "<gray>Press <key:key.sneak> to skip this");
});
```

With `canSkip` players can end it by sneaking. `onEnd` runs when it's over and they're back.

Without `lookAt`, the camera looks the same way as the places do. So stand somewhere, look at something nice and save that place:

```java
playerCommand("film", "add", (player, args) -> {
	List<Location> places = vars.getList("film", Location.class);
	places.add(player.getLocation());
	vars.set("film", places);
	send(player, "<green>The film has " + places.size() + " places now.");
}).permission("my.film");

playerCommand("film", (player, args) -> {
	List<Location> places = vars.getList("film", Location.class);
	if (places.isEmpty()) send(player, "<red>Use /film add first.");
	else cutscene(player, seconds(3) * places.size(), places);
});
```

The camera has the same speed all the time and goes smoothly around corners. For text in it, use [steps](time.md#steps):

```java
on(PlayerJoinEvent.class, event -> {
	Player player = event.getPlayer();
	List<Location> places = vars.getList("film", Location.class);
	if (player.hasPlayedBefore() || places.isEmpty()) return;
	steps(player, () -> {
		cutscene(player, seconds(10), places);
		title(player, "<gold>Welcome!", "<gray>This is our town", seconds(4));
		pause(seconds(5));
		title(player, "", "<gray>and that's your new home", seconds(4));
	});
});
```

Meanwhile nobody can hurt the player, and others don't see them. When someone teleports them, it's over and they stay there. All places have to be in the same world.

## permissions

<!-- search: permission rank group perk luckperms operator op allow deny give take haspermission addattachment -->

`hasPermission` tells whether a player may do something, and operators may do everything. For a command there's [an option](commands.md#options).

`permissions` gives them to a player. It works for the ones of your scripts, of other plugins and of the server, where they look like `minecraft.command.kick`. A `-` in front takes one away.

```java
public class Perks extends Script {
	@Override
	public void load() {
		players().forEach(this::givePerks);
		on(PlayerJoinEvent.class, event -> givePerks(event.getPlayer()));
		on(PlayerLevelChangeEvent.class, event -> givePerks(event.getPlayer()));

		playerCommand("glow", (player, args) -> {
			player.setGlowing(!player.isGlowing());
		}).permission("perks.glow");
	}

	private void givePerks(Player player) {
		if (player.getLevel() >= 30) permissions(player, "perks.glow", "minecraft.command.weather");
		else if (player.getLevel() >= 10) permissions(player, "perks.glow");
		else permissions(player);
	}
}
```

When you use it again, they only have the new ones. They stay until the player leaves or the script unloads.

[`scripts/Ranks.java`](scripts.md#ranksjava) has ranks with permissions.

## money

<!-- search: economy balance vault essentials essentialsx coins currency cash bank account pay buy sell price cost afford wallet -->

`money(player)` is what a player has, also when they're offline. In a message it looks like $1,250, and `money(50)` is how an amount looks.

```java
playerCommand("diamond", (player, args) -> {
	if (!money(player).take(50)) {
		send(player, "<red>That costs " + money(50) + ", and you have " + money(player) + ".");
		return;
	}
	player.give(ItemStack.of(Material.DIAMOND));
	send(player, "<green>Here you go! You have " + money(player) + " left.");
});

on(EntityDeathEvent.class, event -> {
	Player killer = event.getEntity().getKiller();
	if (killer != null) money(killer).add(5);
});
```

| You write | What it does |
|---|---|
| `money(player).get()` | How much it is, like 1250.5 |
| `money(player).has(50)` | Whether it's 50 or more |
| `money(player).add(50)` | Gives them 50 |
| `money(player).take(50)` | Takes 50 away. When they don't have that much, it's `false`, and they keep what they have. |
| `money(player).pay(other, 50)` | Takes 50 away and gives it to someone else. It's also `false` when they don't have that much. |
| `money(player).set(50)` | Makes it exactly 50 |

When your server has a plugin for money, like EssentialsX, and [Vault](https://modrinth.com/plugin/vaultunlocked), this is the money of that plugin. The log says so when the server starts.

Otherwise script.java has its own. It's in the variable `money` of each player, so `vars.top("money", 10)` gives the richest ones. How it looks is in `config.yml`:

```yaml config.yml
money: "<amount> coins"
```

An amount can't be below 0. Otherwise someone could write `/pay Alex -100` to get money from Alex. In commands, `<amount>` only takes 1 or higher, and `<price:0.01..>` also takes cents.

[`scripts/Money.java`](scripts.md#moneyjava) has `/pay` and the like, and [`scripts/Shop.java`](scripts.md#shopjava) is a shop.

## your own advancement

<!-- search: advancement achievement quest progress tab challenge goal task criteria reward level steps toast grant revoke -->

`customAdvancement` makes your own advancement. Players find it when they press L, in a tab next to those of the game.

```java
ScriptAdvancement start = customAdvancement("start", Material.GRASS_BLOCK, "<gold>Our server", "Can you do all of them?")
		.needs(0)
		.background(Material.DEEPSLATE);

ScriptAdvancement miner = customAdvancement("miner", Material.IRON_PICKAXE, "Miner", "Break 100 stones")
		.after(start)
		.needs(100)
		.onDone(player -> player.give(ItemStack.of(Material.DIAMOND, 3)));

ScriptAdvancement cave = customAdvancement("cave", Material.ENDER_EYE, "What's this?", "Find the secret cave")
		.after(miner)
		.frame(AdvancementDisplay.Frame.CHALLENGE)
		.hidden();

on(BlockBreakEvent.class, event -> {
	if (event.getBlock().getType() == Material.STONE) miner.add(event.getPlayer(), 1);
});

// Or an area, or a click on a sign
playerCommand("secret", (player, args) -> cave.give(player));
```

First comes a name that only scripts see, then the picture, the title and what someone has to do. The first one in a tab also gives the tab its picture and its title. With `needs(0)` everyone has it from the start.

| You write | What it does |
|---|---|
| `.after(miner)` | Puts it behind another one, with a line between them. Without this it gets its own tab. |
| `.needs(100)` | Says how many steps it has. The game shows how many a player did. |
| `.frame(AdvancementDisplay.Frame.GOAL)` | Makes it round. `CHALLENGE` is for the hard ones, and plays a sound. |
| `.hidden()` | Players only see it when they have it |
| `.background(Material.DEEPSLATE)` | Changes what's behind the tab. It can also be [your own picture](textures.md#pictures-on-items), like `"stars.png"`. |
| `.onDone(player -> ...)` | Runs when a player gets it |
| `.quiet()` | Doesn't tell everyone in the chat |

And this is for players:

| You write | What it does |
|---|---|
| `miner.add(player, 1)` | Counts one more step. With the last one they get it. |
| `miner.set(player, 50)` | Says how many steps they did, for things that can also get less, like money |
| `miner.give(player)` | Gives it to them right away |
| `miner.take(player)` | Takes it away, and all steps too |
| `miner.count(player)` | How many steps they did |
| `miner.isDone(player)` | Whether they have it |

`customAdvancement("miner")` gets it in another method or another script. To try one, use `/script advancement miner`: you get it, and the next time you lose it again.

Players keep their steps when the script reloads and when the server restarts. They're in [their variables](variables.md#for-each-player), so `vars.of(player).get("advancements.miner")` is the number, or `true` when they have it.

[`scripts/Achievements.java`](scripts.md#achievementsjava) has some with levels and prizes. When you only want the small window at the top right, use [`toast`](messages.md#toast).

## effects

<!-- search: potion effect speed jump night vision invisibility strength level duration -->

`effect` gives a player or a mob a potion effect. The number at the end is the level, so 2 is Speed II. Without the time it stays.

```java
playerCommand("boost", (player, args) -> {
	effect(player, PotionEffectType.SPEED, seconds(30), 2);
	effect(player, PotionEffectType.JUMP_BOOST, seconds(30));
	send(player, "<green>30 seconds. Go!");
});

playerCommand("nightvision", (player, args) -> {
	PotionEffectType type = PotionEffectType.NIGHT_VISION;
	if (player.hasPotionEffect(type)) player.removePotionEffect(type);
	else effect(player, type);
});
```

With `new PotionEffect(...)` from Bukkit you can also hide the particles, like in the example at [load and unload](script.md#load-and-unload).

## kick and ban

<!-- search: kick ban tempban staff reason days maintenance -->

After `kick` they can come right back. `ban` keeps them out for as long as you say.

```java
command("staffonly", (sender, args) -> {
	for (Player player : players()) {
		if (player.hasPermission("my.staff")) continue;
		player.kick(text("<red>Only staff can play right now."));
	}
}).permission("my.staffonly");

// "/tempban Steve 7" bans Steve for a week
command("tempban", "<player> <days:1..365>", (sender, args) -> {
	Player player = args.player("player");
	Duration time = Duration.ofDays(args.number("days"));
	// The reason, how long, who did it, and if they have to leave right away
	player.ban("No griefing", time, sender.getName(), true);
	broadcast("<red>" + player.getName() + " is banned for " + args.number("days") + " days.");
}).permission("my.tempban");
```
