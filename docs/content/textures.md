# textures

Your own pictures, armor, 3D models with animations, and sounds. Players get them by themselves, in a resource pack.

## pictures on items

<!-- search: texture resource pack resourcepack custom item look icon png jpg image custommodeldata model skin animated animation gif ruby -->

Save a picture in the folder `plugins/script.java/pack`, for example one with 16 x 16 pixels as `ruby.png`. `texture` gives an item that look.

```java
playerCommand("ruby", (player, args) -> {
	player.give(texture(item(Material.EMERALD, "<red>Ruby"), "ruby.png"));
}).permission("my.ruby");

// It's still a sword, it only looks different
customItem("fireblade", item(Material.DIAMOND_SWORD, "<gold>Fireblade"))
		.texture("fireblade.png")
		.onHit((player, target) -> target.setFireTicks(60));
```

You don't have to make a resource pack. script.java puts all files of that folder in one, and [players get it](#how-players-get-it) when they join. After you save a file, everyone who's online gets the new one.

| File | What you can do with it |
|---|---|
| PNG, or another picture | Put it on items, [on blocks](blocks.md#your-own-block), [in texts](#icons-in-texts), [behind menus](#menu-background) or [on armor](#armor-and-hats) |
| OGG | Play it as [a sound](#your-own-sounds) |
| BBMODEL, a project of Blockbench | Give items [a 3D model](#3d-models), [make blocks with it](blocks.md#blocks-with-3d-models), or let [mobs and NPCs](#models-that-move) look like it |

Files can also be in folders, like `texture(item, "gems/ruby.png")`. When Minecraft can't use one of them, the console says why.

When a file is on a website, [`/script get <link> ruby`](start.md#scripts-from-a-website) saves it in that folder for you.

A picture can move, like lava does. Put several pictures of the same size below each other in one file for that: 16 x 64 pixels are 4 pictures.

## icons in texts

<!-- search: icon emoji symbol picture chat message font glyph rank badge logo title sidebar tab list unicode character coin heart -->

`icon` puts a picture from the folder `pack` in a text. That works in the chat, on the sidebar, in the names of items and everywhere else where text can have colors.

```java
playerCommand("purse", (player, args) -> {
	send(player, icon("coin.png") + " <gold>" + vars.of(player).getInt("coins"));
});

// As big as the picture is
playerCommand("logo", (player, args) -> title(player, bigIcon("logo.png"), "<gray>Have fun!"));
```

An `icon` is as high as the text, and that's 9 pixels at most. The file can have 256 x 256 pixels at most.

## menu background

<!-- search: gui background custom menu texture picture chest inventory design window rows pixels size -->

`background` puts a picture behind a whole [menu](items.md#chest-menu). It goes in front of the title.

```java
playerCommand("magicshop", (player, args) -> {
	menu(background("shop.png") + "<white>Magic shop", 3)
			.button(13, Material.ENDER_PEARL, "<light_purple>Take one", user -> {
				user.give(ItemStack.of(Material.ENDER_PEARL));
			})
			.open(player);
});
```

The picture starts at the top left corner of the window. A menu with 3 rows is 176 x 168 pixels with the inventory of the player below it. Each row more or less is 18 pixels: with 1 row it's 176 x 132, and with 6 rows 176 x 222.

Players see Minecraft's own window through the transparent parts. A picture that's less high leaves the inventory as it is.

## armor and hats

<!-- search: custom armor texture hat helmet crown wear wearable space suit chestplate equip cosmetic wings elytra equipment -->

`wearable` lets players wear something that isn't armor. On the head they wear the item itself, so that's how you make a hat. `armor` changes what someone looks like who wears it.

```java
customItem("crown", item(Material.GOLD_INGOT, "<gold>Crown")).texture("crown.png").wearable(EquipmentSlot.HEAD);

// It has one look in the hand, and another one when someone wears it
ScriptItem suit = customItem("spacesuit", item(Material.IRON_CHESTPLATE, "<white>Space suit"))
		.texture("suit.png")
		.armor("suit_worn.png");

playerCommand("suitup", (player, args) -> player.getInventory().setChestplate(suit.item()));
```

The picture for `armor` has 64 x 32 pixels and is painted like Minecraft's own. The easiest way is to change one of those. They're in the jar file of the game, in `assets/minecraft/textures/entity/equipment/humanoid`, and the ones for leggings in `humanoid_leggings`. More pixels work too: 128 x 64, 256 x 128 and so on.

## 3d models

<!-- search: blockbench bbmodel model json custom item block furniture item display cosmetic hat gun weapon export -->

Make them with [Blockbench](https://www.blockbench.net), and save the project in the folder `pack`. That's the file with `.bbmodel` at the end. You don't have to export anything, and the pictures are in that file too.

```java
customItem("lantern", item(Material.TORCH, "<yellow>Old lantern")).texture("lantern.bbmodel");
```

When it's a "Java Block/Item" in Blockbench, you choose there how big it is in the hand and on the head, under "Display". All other projects get as big as a normal item.

For chairs, lamps and other things that players place, [make a block with it](blocks.md#blocks-with-3d-models). And with `model`, it stands [somewhere in the world](#models-that-move).

A JSON file that Blockbench exported as a Block/Item Model works too. Its pictures go next to it, with the names that they have in Blockbench.

## models that move

<!-- search: animation animate animated blockbench bbmodel bone bones rig modelengine model engine bettermodel mythicmobs custom mob boss npc statue decoration windmill door keyframe idle walk attack death hitbox sound effects -->

`model` puts a project of Blockbench in the world, with its animations. The one with the name `idle` plays all the time.

You don't have one yet? Take [this robot](https://grass06.github.io/script.java/robot.bbmodel), or let `/script get https://grass06.github.io/script.java/robot.bbmodel` put it in the folder `pack`. It can do everything that's below. [`scripts/RobotPet.java`](scripts.md#robotpetjava) makes a pet out of it.

```java
Model windmill = model(new Location(world("world"), 20.5, 70, 5.5), "windmill.bbmodel").size(2);
windmill.onClick(player -> windmill.animate("fast"));
```

It isn't saved in the world, so there are never two of them. When the script goes, the windmill goes too.

Mobs and NPCs can also look like that. Their name is above it, and nobody sees what's inside.

```java
customMob("golem", Zombie.class, "<gray>Stone golem")
		.health(80)
		.speed(0.7)
		.model("golem.bbmodel")
		.every(seconds(10), golem -> {
			animate(golem, "stomp");
			// The foot is on the ground after half a second
			later(10, () -> {
				for (Player player : golem.getLocation().getNearbyPlayers(5)) player.setVelocity(new Vector(0, 0.8, 0));
			});
		});

Npc guard = npc(new Location(world("world"), 10.5, 64, 3.5, 180, 0), "<gold>Guard").model("guard.bbmodel").lookAtPlayers();
guard.onClick(player -> guard.animate("wave"));
```

Animations with these names play by themselves:

| Name in Blockbench | When it plays |
| --- | --- |
| `idle` | All the time, when there's nothing else to do |
| `walk` | While it moves |
| `attack` | It hits someone, or it shoots |
| `hurt` | It loses health. It's also red for a moment then, like all mobs |
| `spawn` | It just appeared |
| `death` | It dies. Without this one it falls over, like all mobs |

All others play when you say so. What comes after the last picture is "Loop Mode" in Blockbench: play once, hold on the last frame, or loop. With `animate(golem, "idle")` it stops.

Two groups are special in Blockbench. The one with the name `head` looks where the mob looks. And what's in `hitbox` isn't there for players: it only says how high the name is, and where they can hit it and click on it.

- The north side in Blockbench is the front.
- A zombie with a model is still a zombie, and it sounds like one. `golem.setSilent(true)` makes it quiet.
- When its model is much bigger or smaller, the zombie inside gets as high as that. So players and arrows hit it where they see it. For a wide model take a wide mob, like a cow or a ravager.
- Don't take spiders, endermen, phantoms and breezes. Players would see their eyes.
- Someone in spectator mode sees the zombie inside too, half transparent. That's how Minecraft shows them everything that's invisible.
- Minecraft only knows cubes. When something else is in your project, like a mesh, the console says what's missing.
- Formulas in animations work too, like `math.sin(query.anim_time * 90) * 5`.
- Animations can have sounds. In Blockbench that's "Animate Effects" at the timeline. Under "Effect" write a sound of the game, like `entity.iron_golem.attack`, or the name of an OGG file in the folder `pack`.
- When you save the project again, everyone sees the new one right away.

## your own sounds

<!-- search: custom sound music ogg mp3 wav song jingle voice audio file play stop convert audacity -->

Save it as an OGG file in the folder `pack`. Then `sound` plays it, just like [the ones of Minecraft](messages.md#sound).

```java
playerCommand("tada", (player, args) -> {
	sound(player, "tada.ogg");
	// It comes from a place, and they hear it from farther away
	sound(player.getWorld().getSpawnLocation(), "horn.ogg", 4, 1);
});

playerCommand("silence", (player, args) -> player.stopAllSounds());
```

Minecraft only plays OGG files. [Audacity](https://www.audacityteam.org) turns an MP3 or WAV file into one, as "Ogg Vorbis". Make it mono when it should come from a place, because Minecraft plays stereo sounds equally loud for everyone.

## a whole resource pack

<!-- search: own resource pack existing zip assets mcmeta namespace other plugin font block textures change vanilla minecraft -->

Do you have a resource pack already? Unzip it in the folder `pack`, so that its folder `assets` is in there. All of it stays as it is, and goes to players together with your other files.

What's in a resource pack has names like `mypack:sword`. Use them in the same places. That also works when players get the resource pack from another plugin or from `server.properties`.

```java
playerCommand("oldsword", (player, args) -> {
	// This one is in assets/mypack/items/sword.json
	player.give(texture(item(Material.IRON_SWORD, "Old sword"), "mypack:sword"));
	// And this one in assets/mypack/sounds.json
	sound(player, "mypack:sword.draw");
});
```

You can change what Minecraft's own things look like too: `assets/minecraft/textures/item/apple.png` is for all apples.

## how players get it

<!-- search: resource pack download prompt required force decline port address proxy velocity bungeecord url host failed config.yml web-port web-address pack-required -->

While a player joins, their game downloads the resource pack. It comes from your server, on the same port that they play on. So you don't need a website for it, and they only download it again when something changed.

The first time, their game asks whether they want it. They can say no and play without it, but then items with your pictures are purple and black cubes. A script can see that:

```java
on(PlayerJoinEvent.class, event -> {
	Player player = event.getPlayer();
	if (!player.hasResourcePack()) {
		send(player, "<yellow>Things look strange without our resource pack. Turn it on in your list of servers: click on Edit.");
	}
});
```

These are in [`config.yml`](start.md#settings):

| Setting | What it does |
|---|---|
| `pack-required` | With `true`, nobody can play without the resource pack. |
| `web-port` | With `0`, it comes from the port of the game. With another number it comes from that port, and your host has to open it. [Your own web pages](server.md#your-own-web-pages) are there too. |
| `web-address` | Where the server can be reached, like `play.example.com:25570`. You only need it when players join somewhere else, or when your host shows another number for the port. Without a number, it's the one of `web-port`. |

What the game asks is `pack.question` in [`texts.yml`](start.md#your-own-language).

## when it doesn't arrive

<!-- search: /script pack resource pack doesnt work purple black missing texture failed download host port allocation closed pterodactyl shared hosting ddos protection web-port web-address declined -->

`/script pack` shows who has the resource pack and who doesn't, and the link where games download it. The server also tries that link itself, and when it doesn't work, it says what to do.

- Many hosts only let the game through on its port. Then the resource pack needs a port of its own: add a second one on the website of your host, and write its number in `web-port`.
- When your host shows another number for that port, players need that one. Write it in `web-address`, like `play.example.com:30123`.
- When players join through a proxy like Velocity, write in `web-address` where the server itself can be reached.
- Someone who said no once isn't asked again. They can change it in their list of servers: click on Edit, and turn on the resource packs.

Use `/script reload all` after you change something in `config.yml`.
