# blocks

Blocks of your own. They have your pictures or a 3D model, and can do something when players click them or step on them.

## your own block

<!-- search: custom block texture picture new building decoration resource pack itemsadder oraxen nexo noteblock mushroom craft -->

Save a picture in the folder `plugins/script.java/pack`, for example one with 16 x 16 pixels as `ruby_block.png`. `customBlock` makes a block that looks like it. Players can place it, break it and build with it, like with all the others.

```java
ScriptBlock rubyBlock = customBlock("ruby_block", "ruby_block.png", "<red>Block of ruby").like(Material.EMERALD_BLOCK);

// 9 rubies make one
ItemStack ruby = texture(item(Material.EMERALD, "<red>Ruby"), "ruby.png");
recipe(rubyBlock.item(), "RRR", "RRR", "RRR").with('R', ruby);
```

`/script block ruby_block` gives you some of them. In a script, that's `player.give(rubyBlock.item(64))`.

The first word is what your worlds remember, so don't change it later. You can change everything else at any time. After you save the picture or the script, everyone who's online sees the difference. Players get the pictures [by themselves](textures.md#how-players-get-it) when they join.

| Method | What it does |
| --- | --- |
| `like(Material.STONE)` | Which block of Minecraft it's similar to. That's for how long it takes to break it, the tool for it, its sounds, and what explosions and pistons do to it. Without this, it's like planks |
| `drops(ruby)` | What falls out when someone breaks it. Without this, that's the block itself, and with `drops()` it's nothing |
| `xp(3, 7)` | How much XP comes out of it |
| `top("crate_top.png")` | [Another picture](#different-sides) for one side. There's also `bottom` and `front` |
| `onClick(player -> ...)` | [Runs code](#clicks-and-steps). There's also `onPlace`, `onBreak` and `onStep` |

## your own ore

<!-- search: custom ore generate normal world vein mining pickaxe fortune silk touch drops xp experience ruby sapphire new chunks -->

This one is in the ground of the normal world, and it has rubies in it.

```java
ScriptBlock rubyOre = customBlock("ruby_ore", "ruby_ore.png", "<red>Ruby ore")
		.like(Material.DIAMOND_ORE)
		.drops(texture(item(Material.EMERALD, "<red>Ruby"), "ruby.png"))
		.xp(3, 7);

// At 2 places in every 16 by 16 blocks, with 4 of them each, between y -60 and y 16
terrain().ore(rubyOre, 2, 4, -60, 16).addTo(world("world"));
```

Like diamond ore, it needs an iron pickaxe. With Fortune there are more rubies, and with Silk Touch it's the ore itself.

Only parts of the world where nobody has been yet get the ore. You can read more about that in [more in normal worlds](world.md#more-in-normal-worlds).

## different sides

<!-- search: top bottom front side face texture picture direction rotate furnace log crate vanilla minecraft: -->

`top` is the picture for the top, and also for the bottom when you don't say that one. A block with a `front` looks at the player who places it, like a furnace does.

```java
customBlock("crate", "crate.png", "<gold>Crate").top("crate_top.png").bottom("minecraft:oak_planks");

customBlock("oven", "oven.png", "<white>Oven")
		.top("oven_top.png")
		.front("oven_front.png")
		.like(Material.FURNACE);
```

`minecraft:oak_planks` is a picture of Minecraft itself. You find their names in the jar file of the game, in `assets/minecraft/textures/block`.

## clicks and steps

<!-- search: onclick onplace onbreak onstep right click interact walk stand trampoline launch pad jump trap owner protect safe storage event -->

A block can run code when someone right clicks it, places it, breaks it or steps on it.

```java
// Everyone finds their own things in it
customBlock("safe", "safe.png", "<gold>Safe").like(Material.IRON_BLOCK).onClick(player -> {
	storage(player, "safe", "<gold>Your safe", 3).open(player);
});

customBlock("trampoline", "trampoline.png", "<green>Trampoline").onStep(player -> {
	player.setVelocity(new Vector(0, 1.2, 0));
	sound(player, Sound.BLOCK_SLIME_BLOCK_FALL);
});

// Only who placed it can break it
customBlock("flag", "flag.png", "<aqua>Flag")
		.onPlace((player, block) -> vars.of(block).set("owner", player))
		.onBreak((player, block, event) -> {
			if (player.getUniqueId().equals(vars.of(block).get("owner", UUID.class))) return;
			event.setCancelled(true);
			send(player, "<red>That isn't your flag.");
		});
```

Next to the player, the code can also take the block, and the event as the third one. Each block can have [its own variables](variables.md#items-mobs-and-blocks).

Players who sneak can still place something on a block with `onClick`, like on a chest. [`scripts/JumpPads.java`](scripts.md#jumppadsjava) is a whole script with a block.

## blocks with 3d models

<!-- search: blockbench model json furniture chair table lamp plant flower statue decoration sit solid walk through collision hitbox transparent -->

Make a model with Blockbench, [like the ones for items](textures.md#3d-models), and save it in the folder `pack`. It's as big as in Blockbench: 16 pixels are one block.

```java
ScriptBlock chair = customBlock("chair", "chair.json", "<yellow>Chair");
chair.onClick((player, block) -> sit(player, block));

// Players can walk through this one
customBlock("fern", "fern.json", "<green>Blue fern").like(Material.FERN).solid(false);
```

The north side in Blockbench is the front, and it looks at the player who places it. [`sit`](players.md#sitting) lets a player sit on it.

They aren't like other blocks in everything:

- Players stand on them and bump into them as if they were a whole block, also when the model is smaller or bigger. With `solid(false)` they don't notice it at all.
- One click breaks them. Explosions and pistons do nothing to them, but an explosion breaks the ones that aren't solid.
- For the server, there's something like a mob in each of them. A few hundred at one place are no problem, but take normal blocks for big walls.

## find and place them

<!-- search: get check which is place set fill area turn into replace setblock blockdata sendblockchange display give -->

`place` turns a block of the world into yours, and `is` tells whether it's one. `fill` of [an area](world.md#blocks-in-an-area) takes them too.

```java
ScriptBlock lamp = customBlock("lamp", "lamp.png", "<yellow>Lamp").like(Material.GLASS);

playerCommand("lamps", (player, args) -> {
	Block block = player.getTargetBlockExact(20);
	if (block == null) send(player, "<red>Look at a block first.");
	else if (lamp.is(block)) send(player, "<yellow>That's a lamp already.");
	else lamp.place(block);
}).permission("my.lamps");

// The whole floor
command("dancefloor", (sender, args) -> {
	area(world("world"), 0, 64, 0, 10, 64, 10).fill(lamp);
}).permission("my.dancefloor");
```

A block with a front or a 3D model can also look to another side: `chair.place(block, BlockFace.EAST)`.

`customBlock` with a block of the world says which one of all scripts it is. With only a name, it finds the one with this name. Both can be `null`. `data` is for everything of Paper that wants to know what a block looks like.

```java
playerCommand("whatsthis", (player, args) -> {
	Block block = player.getTargetBlockExact(20);
	ScriptBlock own = block == null ? null : customBlock(block);
	send(player, own == null ? "<gray>Nothing special." : "<gray>That's from a script. You can have one:");
	if (own != null) player.give(own.item());
});

// Only this player sees it, and when they click on it, it's gone
playerCommand("mirage", (player, args) -> {
	ScriptBlock safe = customBlock("safe");
	if (safe != null) player.sendBlockChange(player.getLocation(), safe.data());
});
```

## worlds made of them

<!-- search: terrain planet moon ground generator own blocks scatter ore spot top cliffs plants rocks -->

[Your own terrain](world.md#your-own-terrain) can be made of them. `ground`, `top`, `cliffs`, `ore` and `scatter` take them in the same places as a material, and `spot.set` does too.

```java
ScriptBlock dust = customBlock("mars_dust", "mars_dust.png", "Mars dust").like(Material.SAND);
ScriptBlock rock = customBlock("mars_rock", "mars_rock.png", "Mars rock").like(Material.STONE);
ScriptBlock plant = customBlock("mars_plant", "mars_plant.json", "Mars plant").solid(false);

World mars = terrain()
		.height((x, z) -> 70 + 25 * noise(x, z, 150))
		.ground(dust, rock)
		.cliffs(rock)
		.scatter(2, plant)
		.scatter(0.3, spot -> {
			for (int y = 0; y < 5; y++) spot.set(0, y, 0, rock);
		})
		.world("mars", World.Environment.THE_END);
```

The ground can't be made of blocks with a 3D model, but they can stand on it. When you save a building [with `area.save`](world.md#blocks-in-an-area), your blocks in it are saved too.

## what to know about them

<!-- search: limit how many work mushroom blocks yml backup move server missing purple black sound wood footsteps transparent glass see through old -->

Minecraft can't have new blocks. So for the server, each of yours is a kind of giant mushroom block that nobody can build in the game, and the resource pack gives that kind your picture. One with a 3D model is an invisible block, with something in it that has the model. You don't have to do anything for that, but some things come from it:

- There's room for 82 of them on a server. One with a `front` takes the room of 4, and one with a 3D model takes none.
- `plugins/script.java/blocks.yml` says which kind is which block. It belongs to your worlds, so take it along when you copy them to another server.
- The pictures can't be see-through, unless the block has a 3D model.
- Steps on it, and the hits while someone breaks it, always sound like wood. All other sounds come from `like`.
- Players without the resource pack see mushroom blocks, and purple and black cubes where there's a 3D model.
- Real mushroom blocks don't change their sides any more when someone places another one next to them.
- When its script is gone, a block stays where it is, but it does nothing, and only players in creative mode can break it. When the script is back, everything works again.
