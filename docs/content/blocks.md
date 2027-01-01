# blocks

Blocks of your own. They have your pictures or a 3D model, or they're a chest or a head that's something special. They can shine, and do something when players click them or all by themselves.

## your own block

<!-- search: custom block texture picture new building decoration resource pack itemsadder oraxen nexo noteblock mushroom craft -->

Save a picture in the folder `plugins/script.java/pack`, for example one with 16 x 16 pixels as `ruby_block.png`. `customBlock` makes a block that looks like it. Players can place it, break it and build with it, like with all the others.

```java
ScriptBlock rubyBlock = customBlock("ruby_block", "ruby_block.png", "<red>Block of ruby").like(Material.EMERALD_BLOCK);

// 9 rubies make one
ItemStack ruby = texture(item(Material.EMERALD, "<red>Ruby"), "ruby.png");
recipe(rubyBlock.item(), "RRR", "RRR", "RRR").with('R', ruby);
```

`/script block ruby_block` gives you 64 of them, and `/script block ruby_block 1 Steve` gives one to Steve. In a script, that's `player.give(rubyBlock.item(64))`.

The first word is what your worlds remember, so don't change it later. You can change everything else at any time, and the blocks that are in the world change too. After you save the picture or the script, everyone who's online sees the difference. Players get the pictures [by themselves](textures.md#how-players-get-it) when they join.

Pictures can also be bigger, like 64 x 64 or 256 x 256 pixels. But then players have more to download.

| Method | What it does |
| --- | --- |
| `like(Material.STONE)` | Which block of Minecraft it's similar to. That's for how long it takes to break it, the tool for it, its sounds, and what explosions and pistons do to it. Without this, it's like planks |
| `drops(ruby)` | What falls out when someone breaks it. Without this, that's the block itself, and with `drops()` it's nothing |
| `xp(3, 7)` | How much XP comes out of it |
| `top("crate_top.png")` | [Another picture](#different-sides) for one side. There's also `bottom` and `front` |
| `light(15)` | [Lets it shine](#lamps) |
| `onClick(player -> ...)` | [Runs code](#clicks-and-steps). There's also `onPlace`, `onBreak` and `onStep` |
| `every(minutes(5), block -> ...)` | Runs code [again and again](#machines-and-plants) for each one in the world |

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

When a big ground of one block looks like tiles, use `turned()`. Then each one is turned another way, like the grass of Minecraft.

```java
customBlock("moss", "moss.png", "<green>Glowing moss").like(Material.MOSS_BLOCK).light(6).turned();
```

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

## lamps

<!-- search: light level glow glowstone torch lantern bright shine luminance emit on off switch dark carpet redstone lamp -->

`light` lets a block shine. The number is from 1 to 15: 15 is as bright as glowstone, and 14 is like a torch.

```java
customBlock("ruby_lamp", "ruby_lamp.png", "<red>Ruby lamp").like(Material.GLOWSTONE).light(15);

// A click turns this one on and off
ScriptBlock off = customBlock("lantern_off", "lantern_off.png", "<gray>Lantern");
ScriptBlock on = customBlock("lantern_on", "lantern_on.png").light(12).drops(off.item());
off.onClick((player, block) -> on.place(block));
on.onClick((player, block) -> off.place(block));
```

The light comes from invisible blocks on its sides, and script.java puts them there and takes them away again. So at least one side needs air or water, or something that light goes through, like a carpet. Pistons and flowing water stop at those blocks, and pistons don't move the lamp.

## machines and plants

<!-- search: every generator machine drop spawn item timer tick again repeat grow crop farm sapling seed random time interval ripe harvest furnace -->

`every` runs code again and again for each of these blocks in the world. The time starts when someone places it.

```java
ItemStack ruby = texture(item(Material.EMERALD, "<red>Ruby"), "ruby.png");

// It makes a ruby every 10 seconds
customBlock("ruby_machine", "ruby_machine.png", "<red>Ruby machine").like(Material.IRON_BLOCK).every(seconds(10), block -> {
	block.getWorld().dropItem(block.getLocation().add(0.5, 1.2, 0.5), ruby);
});

// It grows for 5 minutes, and then there are 3 tomatoes on it
ItemStack tomato = texture(item(Material.APPLE, "<red>Tomato"), "tomato.png");
ScriptBlock ripe = customBlock("ripe_tomatoes", "ripe_tomatoes.json").like(Material.WHEAT).solid(false).drops(tomato.asQuantity(3));
customBlock("tomatoes", "tomatoes.json", "<green>Tomato plant").like(Material.WHEAT).solid(false)
		.every(minutes(5), block -> ripe.place(block));
```

It only goes on while a player isn't too far away, like with a furnace. A block that comes from a command or another plugin starts a few seconds later. [`scripts/Generators.java`](scripts.md#generatorsjava) is a whole script with machines that players can make better.

## blocks with 3d models

<!-- search: blockbench model json furniture chair table lamp plant flower statue decoration sit solid walk through collision hitbox transparent -->

Make a model with Blockbench, [like the ones for items](textures.md#3d-models), and save the project in the folder `pack`. It's as big as in Blockbench: 16 pixels are one block.

```java
ScriptBlock chair = customBlock("chair", "chair.bbmodel", "<yellow>Chair");
chair.onClick((player, block) -> sit(player, block));

// Players can walk through this one
customBlock("fern", "fern.bbmodel", "<green>Blue fern").like(Material.FERN).solid(false);
```

The north side in Blockbench is the front, and it looks at the player who places it. [`sit`](players.md#sitting) lets a player sit on it.

Blocks don't play animations. Something that moves is [a model without a block](textures.md#models-that-move).

They aren't like other blocks in everything:

- Players stand on them and bump into them as if they were a whole block, also when the model is smaller or bigger. With `solid(false)` they don't notice it at all.
- One click breaks them. Explosions and pistons do nothing to them, but an explosion breaks the ones that aren't solid.
- For the server, there's something like a mob in each of them. A few hundred at one place are no problem, but take normal blocks for big walls.

## special chests and heads

<!-- search: normal vanilla minecraft block without picture texture resource pack hopper furnace barrel spawner skull trash can present gift sell chest fast item -->

A block can also look like always. Give `customBlock` an item instead of a picture, and your script knows which of these blocks are special, also after a restart. Players don't need the resource pack for that.

```java
// What's in it is gone after a while
customBlock("trash_can", item(Material.BARREL, "<gray>Trash can")).every(seconds(30), block -> {
	((Barrel) block.getState()).getInventory().clear();
});

// Whoever clicks on it first gets the diamonds
customBlock("present", head("MHF_Present2", "<red>Present")).onClick((player, block) -> {
	block.setType(Material.AIR);
	player.give(ItemStack.of(Material.DIAMOND, random(1, 3)));
});

// Players can take this one along with a pickaxe
customBlock("zombie_spawner", item(Material.SPAWNER, "<green>Zombie spawner")).onPlace((player, block) -> {
	CreatureSpawner spawner = (CreatureSpawner) block.getState();
	spawner.setSpawnedType(EntityType.ZOMBIE);
	spawner.update();
});
```

They work like the block that they are: hoppers take things out of the chest, and what's inside falls out when someone breaks it. You can also use everything else on this page, like `drops`, `light` and `place`. Only the pictures stay the same.

- A chest with `onClick` doesn't open by itself any more. Your code can still do it, with `player.openInventory(((Chest) block.getState()).getInventory())`.
- They stay where they are, and stay what they are. Pistons don't move them, sand doesn't fall, copper doesn't get old, fire doesn't burn them away, leaves don't rot off, and a sponge doesn't get wet.
- Like always, some only fall out with the right tool. By hand, a hopper is just gone.
- Beds, doors, high plants, shulker boxes and beehives can't be special.

A TNT can be special too. With `onPrime` your script hears right when something lights it, and the block is still there then, so you can do your own thing:

```java
// A much bigger boom
customBlock("mega_tnt", item(Material.TNT, "<red>Mega TNT")).onPrime((block, event) -> {
	event.setCancelled(true);
	block.setType(Material.AIR);
	block.getWorld().createExplosion(block.getLocation().toCenterLocation(), 8);
});
```

With `onExplode` a block does something when a TNT or a creeper blows it up. It works for any of your blocks, not only normal ones:

```java
// Hidden gold that only an explosion reveals
customBlock("gold_rock", item(Material.STONE, "<gray>Gold rock")).onExplode(block -> {
	block.getWorld().dropItem(block.getLocation().toCenterLocation(), ItemStack.of(Material.GOLD_INGOT, 3));
});
```

With `onHit` a block reacts when an arrow or another projectile hits it, good for targets and traps:

```java
// A target that blows up when you shoot it
customBlock("boom_target", item(Material.TARGET, "<gold>Boom target"))
		.onHit(block -> block.getWorld().createExplosion(block.getLocation().toCenterLocation(), 3));
```

With `onPower` a block hears when redstone turns it on or off. That works for blocks that react to redstone by themselves, like lamps, doors and rails:

```java
// Drops a diamond each time redstone powers it
customBlock("payout", item(Material.REDSTONE_LAMP, "<gold>Payout")).onPower((block, event) -> {
	if (event.getNewCurrent() > 0) block.getWorld().dropItem(block.getLocation().toCenterLocation(), ItemStack.of(Material.DIAMOND));
});
```

`unbreakable` means nobody can break it, like bedrock, and `blastproof` means no explosion ever destroys it. Both together make a block for spawn or a safe room:

```java
customBlock("spawn_block", item(Material.POLISHED_DEEPSLATE, "<aqua>Spawn block")).unbreakable().blastproof();
```

`onPunch` is like `onClick`, but for a left click instead of a right click:

```java
// Punch this block to get a hint
customBlock("hint_block", item(Material.BOOKSHELF, "<gold>Hint")).onPunch((player, block) -> send(player, "<yellow>You found a secret!"));
```

With `onNote` a note block tells you each time it plays a note. The event says which instrument it was:

```java
// A thunder drum: a harmless flash of lightning each time it plays
customBlock("thunder_drum", item(Material.NOTE_BLOCK, "<gold>Thunder drum"))
		.onNote(block -> block.getWorld().strikeLightningEffect(block.getLocation()));
```

With `onDispense` a dispenser does its own thing when it fires. `event.setCancelled(true)` stops the normal shooting, so your block can do something else instead:

```java
// A zapper: instead of dropping the item, it strikes lightning where it faces
customBlock("zapper", item(Material.DISPENSER, "<gold>Zapper")).onDispense((block, event) -> {
	event.setCancelled(true);
	block.getWorld().strikeLightning(block.getLocation().add(event.getVelocity().multiply(5)));
});
```

`onFertilize` runs when a player uses bone meal on your block, so you can give a reward or grow something of your own:

```java
// Bone meal this soil for a surprise
customBlock("magic_soil", item(Material.FARMLAND, "<green>Magic soil"))
		.onFertilize((player, block) -> send(player, "<green>The soil blooms!"));
```

`onShear` runs when a player shears your block (a pumpkin):

```java
// Shear this pumpkin for a hint
customBlock("magic_pumpkin", item(Material.PUMPKIN, "<gold>Magic pumpkin"))
		.onShear((player, block) -> send(player, "<yellow>Snip! Something fell out."));
```

`onCook` runs when a furnace, smoker, blast furnace or campfire finishes cooking, and `onRing` when a bell is rung:

```java
// This furnace flashes when it finishes smelting
customBlock("magic_furnace", item(Material.FURNACE, "<gold>Magic furnace"))
		.onCook(block -> block.getWorld().strikeLightningEffect(block.getLocation()));

// Ring this bell to call down a storm
customBlock("storm_bell", item(Material.BELL, "<aqua>Storm bell"))
		.onRing(block -> block.getWorld().strikeLightning(block.getLocation()));
```

`onSign` runs when a player writes on a sign, so you can make warp signs, shop signs or anything that reads what they typed with `event.line(0)`:

```java
// Write on this sign to set it up
customBlock("warp_sign", item(Material.OAK_SIGN, "<gold>Warp sign"))
		.onSign((player, block) -> send(player, "<green>Your warp sign is ready!"));
```

`onBrew` runs when a brewing stand finishes, like `onCook` for a furnace:

```java
// This brewing stand sparkles when a batch is done
customBlock("magic_stand", item(Material.BREWING_STAND, "<light_purple>Magic stand"))
		.onBrew(block -> block.getWorld().strikeLightningEffect(block.getLocation()));
```

`onMoisture` runs when farmland dries out or gets wet, and `onCauldron` when a cauldron fills or empties:

```java
// This farmland never dries out
customBlock("wet_farm", item(Material.FARMLAND, "<green>Wet farmland"))
		.onMoisture((block, event) -> event.setCancelled(true));

// This cauldron flashes whenever its level changes
customBlock("magic_cauldron", item(Material.CAULDRON, "<aqua>Magic cauldron"))
		.onCauldron(block -> block.getWorld().strikeLightningEffect(block.getLocation()));
```

`onPot` runs when a player puts a plant in a flower pot or takes one out, and `onBloom` when a sculk catalyst blooms:

```java
// Plant something in this pot and it thanks you
customBlock("magic_pot", item(Material.FLOWER_POT, "<green>Magic pot"))
		.onPot((player, block) -> send(player, "<green>A fine choice!"));

// This sculk catalyst sparkles when it blooms
customBlock("magic_sculk", item(Material.SCULK_CATALYST, "<dark_aqua>Magic sculk"))
		.onBloom(block -> block.getWorld().strikeLightningEffect(block.getLocation()));
```

[`scripts/SellChest.java`](scripts.md#sellchestjava) is a whole script with a chest.

## find and place them

<!-- search: get check which is place set fill area turn into replace setblock blockdata sendblockchange display give -->

`place` turns a block of the world into yours, and `is` tells whether it's one. `fill` of [an area](world.md#blocks-in-an-area) takes them too.

```java
ScriptBlock lamp = customBlock("lamp", "lamp.png", "<yellow>Lamp").like(Material.GLASS).light(15);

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

Minecraft can't have new blocks. So for the server, each of yours is a kind of giant mushroom block that nobody can build in the game, and the resource pack gives that kind your picture. One with a 3D model is an invisible block, with something in it that has the model, and [special chests and heads](#special-chests-and-heads) are just what they look like. You don't have to do anything for that, but some things come from it:

- There's room for 82 pictures on a server. A block with a `front` takes the room of 4. Those with a 3D model and special chests take none.
- `plugins/script.java/blocks.yml` says which kind is which block. It belongs to your worlds, so take it along when you copy them to another server.
- The pictures can't be see-through, unless the block has a 3D model.
- Steps on it, and the hits while someone breaks it, always sound like wood. All other sounds come from `like`.
- Players without the resource pack see mushroom blocks, and purple and black cubes where there's a 3D model.
- Real mushroom blocks don't change their sides any more when someone places another one next to them. Ones that builders placed before can look like yours now, mostly at the bottom of something big. Break those in creative mode, and place them again.
- WorldEdit can copy your blocks, but don't turn or mirror them there, because most of them would be other blocks then. It also can't copy the ones with a 3D model, and neither can `/clone`: only something invisible is left of them. A special chest becomes a normal one there. [`area.save`](world.md#blocks-in-an-area) takes them all along.
- When its script is gone, a block stays where it is, but it does nothing, and only players in creative mode can break it. When the script is back, everything works again.
