package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.event.block.AnvilDamagedEvent;
import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import dev.scriptjava.internal.ScriptClassLoader;
import io.papermc.paper.event.block.BlockBreakBlockEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import org.bukkit.ExplosionResult;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.TreeType;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Marker;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BlockVector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Normal blocks of Minecraft that are something special for a script, like a fast hopper. */
class SpecialBlockTest extends RunningScriptTest {
	@TempDir
	Path folder;
	private final FakeWorld world = new FakeWorld("world");
	private final FakeSender steve = FakeSender.player("Steve");
	private final Player player = steve.player();
	private final Block place = world.block(1, 64, 1);
	private ScriptBlock hopper;

	@BeforeEach
	void setUpServer() throws IOException {
		ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", folder.resolve("ruby.png").toFile());
		Files.writeString(folder.resolve("chair.json"), "{\"elements\": []}");
		PackFolder.current = new PackFolder(folder, _ -> {});
		PackFolder.current.read();
		platform.online.add(player);
		platform.loadedChunks.add(place.getChunk());
		steve.place = world.at(1.5, 64, 4.5);
	}

	@AfterEach
	void close() {
		runtime.close();
		PackFolder.current = null;
	}

	private static FakeItem item(Material type) {
		FakeItem item = new FakeItem(type.name());
		item.type = type;
		return item;
	}

	/** Steve holds one. */
	private void startWithHopper() throws Throwable {
		start(script -> hopper = script.customBlock("fast_hopper", item(Material.HOPPER)));
		steve.hand = hopper.item();
	}

	private ScriptRuntime another() {
		return runtime(new ScriptClassLoader(Map.of(), getClass().getClassLoader()));
	}

	/** Lets the server place what Steve holds, and tells whether it's still there then. */
	private boolean placeAt(Block at) {
		return platform.blocks.place(player, at, at, FakeWorld.data("minecraft:" + steve.hand.getType().name().toLowerCase(Locale.ROOT)), steve.hand, EquipmentSlot.HAND);
	}

	private static String error(Runnable code) {
		return assertThrows(RuntimeException.class, code::run).getMessage();
	}

	@Test
	void itsANormalItemWithAMark() throws Throwable {
		FakeItem many = item(Material.HOPPER);
		many.setAmount(5);
		start(script -> hopper = script.customBlock("Fast_Hopper", many));
		assertSame(hopper, Script.customBlock("fast_hopper"));
		assertSame(Material.HOPPER, hopper.item().getType());
		assertNull(((FakeItem) hopper.item()).look);
		assertEquals(1, hopper.item().getAmount());
		assertEquals(3, hopper.item(3).getAmount());
		assertTrue(hopper.is(hopper.item()));
		assertFalse(hopper.is(many));
		platform.tick(2);
		// It takes no room, and players need no resource pack for it.
		assertEquals(0, platform.blocks().known().size());
	}

	@Test
	void theWorldRemembersWhichOnesAreSpecial() throws Throwable {
		startWithHopper();
		hopper.onPlace((who, block) -> heard.add(who.getName() + " placed " + block + " " + hopper.is(block)));
		assertTrue(placeAt(place));
		assertEquals(List.of("Steve placed 1 64 1 true"), heard);
		assertSame(hopper, Script.customBlock(place));
		// The server does that part.
		assertEquals(List.of(), platform.blocks.sounds);
		steve.hand = item(Material.HOPPER);
		Block normal = world.block(2, 64, 1);
		assertTrue(placeAt(normal));
		assertNull(Script.customBlock(normal));
		platform.tick(100);
		assertTrue(hopper.is(place));

		runtime.close();
		assertNull(Script.customBlock(place));
		platform.restartBlocks();
		start(another(), script -> assertTrue(script.customBlock("fast_hopper", item(Material.HOPPER)).is(place)));
	}

	/** A torch is another block when it's on a wall. */
	@Test
	void itCanBeAnotherBlockOnAWall() throws Throwable {
		start(script -> hopper = script.customBlock("magic_torch", item(Material.TORCH)));
		steve.hand = hopper.item();
		platform.blocks.place(player, place, place, FakeWorld.data("minecraft:wall_torch[facing=east]"), steve.hand, EquipmentSlot.HAND);
		assertTrue(hopper.is(place));
		// Some plugins only ask whether someone could build there, and there's another block then.
		Block stone = world.block(3, 64, 3);
		stone.setType(Material.STONE);
		platform.fire(new BlockPlaceEvent(stone, FakeBlocks.state(stone, Material.STONE), stone, steve.hand, player, true, EquipmentSlot.HAND));
		assertFalse(hopper.is(stone));
	}

	@Test
	void anotherOneInItsPlaceIsNormal() throws Throwable {
		startWithHopper();
		placeAt(place);
		place.setType(Material.STONE);
		assertNull(Script.customBlock(place));
		place.setType(Material.AIR);
		steve.hand = item(Material.HOPPER);
		placeAt(place);
		assertNull(Script.customBlock(place));

		// With commands, nobody hears about it.
		hopper.place(place);
		assertTrue(hopper.is(place));
		place.setType(Material.AIR);
		platform.tick(20);
		place.setType(Material.HOPPER);
		assertNull(Script.customBlock(place));
		assertEquals("{}", place.getChunk().getPersistentDataContainer().toString());
	}

	@Test
	void whenSomeoneSaysNoItWasNeverThere() throws Throwable {
		startWithHopper();
		runtime.listen(BlockPlaceEvent.class, EventPriority.HIGHEST, event -> event.setCancelled(true));
		assertFalse(placeAt(place));
		place.setType(Material.HOPPER);
		assertNull(Script.customBlock(place));
	}

	@Test
	void itGivesItselfBack() throws Throwable {
		startWithHopper();
		placeAt(place);
		// Like a spawner. Else it would give some every time that someone puts it somewhere else.
		platform.blocks.usualXp = 20;
		assertEquals(0, platform.blocks.breakIt(player, place).getExpToDrop());
		assertEquals(List.of("HOPPER at 1 64 1"), platform.blocks.dropped);
		platform.blocks.dropped.clear();
		hopper.drops(new FakeItem("gem")).xp(5);
		assertEquals(5, platform.blocks.breakIt(player, place).getExpToDrop());
		assertEquals(List.of("gem at 1 64 1"), platform.blocks.dropped);
		Block normal = world.block(2, 64, 1);
		normal.setType(Material.HOPPER);
		assertEquals(20, platform.blocks.breakIt(player, normal).getExpToDrop());
		assertEquals(1, platform.blocks.dropped.size());
	}

	@Test
	void alsoWhenNobodyBreaksIt() throws Throwable {
		startWithHopper();
		placeAt(place);
		BlockDestroyEvent event = new BlockDestroyEvent(place, FakeWorld.data("minecraft:air"), place.getBlockData(), 0, true);
		platform.fire(event);
		assertFalse(event.willDrop());
		assertEquals(List.of("HOPPER at 1 64 1"), platform.blocks.dropped);
	}

	private List<Block> explode() {
		List<Block> hit = new ArrayList<>(List.of(place));
		platform.fire(new EntityExplodeEvent(player, world.at(1.5, 64.5, 3.5), hit, 1, ExplosionResult.DESTROY));
		return hit;
	}

	@Test
	void explosionsBreakItLikeAllOthers() throws Throwable {
		startWithHopper();
		placeAt(place);
		explode();
		assertSame(Material.AIR, place.getType());
		assertEquals(List.of("HOPPER at 1 64 1"), platform.blocks.dropped);
		platform.blocks.tough.add(Material.OBSIDIAN);
		hopper.like(Material.OBSIDIAN).place(place);
		assertEquals(List.of(), explode());
		assertTrue(hopper.is(place));
	}

	@Test
	void nothingMovesIt() throws Throwable {
		startWithHopper();
		Block normal = world.block(1, 64, 5);
		normal.setType(Material.HOPPER);
		placeAt(place);
		for (Block block : List.of(place, normal)) {
			BlockPistonExtendEvent push = new BlockPistonExtendEvent(world.block(1, 64, 0), List.of(block), BlockFace.SOUTH);
			platform.fire(push);
			assertEquals(block == place, push.isCancelled());
			// It's the same when sand starts to fall.
			EntityChangeBlockEvent take = new EntityChangeBlockEvent(new FakeEntity(Enderman.class, world.at(1.5, 64, 3.5)).entity(), block, FakeWorld.data("minecraft:air"));
			platform.fire(take);
			assertEquals(block == place, take.isCancelled());
		}
	}

	private boolean isClickCancelled(Block block) {
		PlayerInteractEvent event = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, steve.hand, block, BlockFace.UP, EquipmentSlot.HAND);
		platform.fire(event);
		return event.isCancelled();
	}

	@Test
	void clicksDoWhatTheyAlwaysDo() throws Throwable {
		startWithHopper();
		Block stone = world.block(3, 64, 3);
		stone.setType(Material.STONE);
		assertFalse(isClickCancelled(stone));
		assertSame(Material.AIR, world.block(3, 65, 3).getType());
		placeAt(place);
		assertFalse(isClickCancelled(place));
		hopper.onClick((_, block) -> heard.add("clicked " + block));
		assertTrue(isClickCancelled(place));
		assertEquals(List.of("clicked 1 64 1"), heard);
	}

	@Test
	void scriptsPutItSomewhere() throws Throwable {
		startWithHopper();
		BlockVariables.of(place).set("owner", "Bob");
		hopper.place(place);
		assertTrue(hopper.is(place));
		assertEquals("minecraft:hopper", place.getBlockData().getAsString());
		// The name and the skin of a head come from the item.
		assertEquals(List.of("HOPPER at 1 64 1"), platform.blocks.dressed);
		assertNull(BlockVariables.of(place).get("owner"));
		hopper.place(place, BlockFace.EAST);
		assertEquals("minecraft:hopper[facing=east]", place.getBlockData().getAsString());
	}

	@Test
	void itLooksLikeItAlwaysDoes() throws Throwable {
		start(script -> {
			hopper = script.customBlock("fast_hopper", item(Material.HOPPER));
			String looks = "The block 'fast_hopper' is a normal one, so it looks like always. For your own pictures, write customBlock(\"fast_hopper\", \"picture.png\").";
			for (Runnable change : List.<Runnable>of(() -> hopper.top("ruby.png"), () -> hopper.bottom("ruby.png"), () -> hopper.front("ruby.png"), () -> hopper.turned())) {
				assertEquals(looks, error(change));
			}
			assertEquals("The block 'fast_hopper' has no 3D model, so it's always solid.", error(() -> hopper.solid(false)));
			assertEquals("The block 'fast_hopper' is something special, and that's more than block data. Put it somewhere with place(block).", error(() -> hopper.data()));
			assertEquals("The block 'fast_hopper' is something special, so the ground can't be made of it. It can stand on it, with scatter.",
					error(() -> script.terrain().ground(hopper)));
			assertEquals("Material.STICK isn't a block. Take an item that's one, like a chest, or make it with customItem.",
					error(() -> script.customBlock("x", item(Material.STICK))));
			platform.blocks.complicated.add(Material.OAK_DOOR);
			assertEquals("Material.OAK_DOOR can't be something special, because it's more than one block or keeps what's inside. Take one that isn't a bed, a door,"
					+ " a high plant or a shulker box.", error(() -> script.customBlock("x", item(Material.OAK_DOOR))));
		});
	}

	@Test
	void areasKeepIt() throws Throwable {
		startWithHopper();
		placeAt(place);
		FakeData file = new FakeData();
		BlockVector size = new BlockVector(2, 1, 1);
		platform.blocks().models.save(file.container(), world.at(1, 64, 1), size);
		assertEquals("{script.java:model/0_0_0=fast_hopper north hopper}", file.container().toString());

		for (Material now : List.of(Material.HOPPER, Material.STONE)) {
			platform.blocks().models.forget(world.at(1, 64, 1), size);
			assertNull(Script.customBlock(place));
			// What's inside came with the file, so nothing puts a new one there.
			place.setBlockData(FakeWorld.data("minecraft:" + now.name().toLowerCase(Locale.ROOT) + "[facing=west]"));
			platform.blocks().models.restore(file.container(), world.at(1, 64, 1));
			assertEquals(now == Material.HOPPER, hopper.is(place));
			assertTrue(place.getBlockData().getAsString().endsWith("[facing=west]"));
		}
	}

	@Test
	void newPartsOfWorldsCanHaveIt() throws Throwable {
		startWithHopper();
		LimitedRegion region = FakeWorld.proxy(LimitedRegion.class, (_, method, args) -> switch (method.getName()) {
			case "isInRegion" -> true;
			case "getWorld" -> world.world();
			case "getBlockData" -> world.block((int) args[0], (int) args[1], (int) args[2]).getBlockData();
			case "setBlockData" -> {
				world.block((int) args[0], (int) args[1], (int) args[2]).setBlockData((BlockData) args[3]);
				yield null;
			}
			case "spawn" -> platform.spawn((Location) args[0], Marker.class, marker -> ((Consumer<Object>) args[2]).accept(marker));
			default -> throw new UnsupportedOperationException(method.toString());
		});
		new Spot(region, new Random(), 0, 64, 0).set(1, 0, 1, hopper, BlockFace.EAST);
		assertEquals("minecraft:hopper[facing=east]", place.getBlockData().getAsString());
		assertEquals(List.of("HOPPER at 1 64 1"), platform.blocks.dressed);
		platform.fire(new EntityAddToWorldEvent(platform.spawned.getFirst().entity(), world.world()));
		platform.tick(1);
		assertTrue(hopper.is(place));
		assertFalse(platform.spawned.getFirst().there);
	}

	/** Or someone who tries things out would think that it doesn't work. */
	@Test
	void onesWithPicturesCanBecomeNormal() throws Throwable {
		Block other = world.block(2, 64, 2);
		start(script -> {
			script.customBlock("ruby", "ruby.png").place(place);
			script.customBlock("chair", "chair.json").place(other);
		});
		runtime.close();
		start(another(), script -> {
			script.customBlock("ruby", item(Material.HOPPER));
			script.customBlock("chair", item(Material.CHEST));
		});
		platform.tick(5);
		assertEquals("HOPPER ruby, CHEST chair", place.getType() + " " + Script.customBlock(place).name + ", " + other.getType() + " " + Script.customBlock(other).name);
	}

	/** There can be something inside, so it stays what it is. */
	@Test
	void aNormalOneStaysWhatItIs() throws Throwable {
		startWithHopper();
		placeAt(place);
		runtime.close();
		start(another(), script -> script.customBlock("fast_hopper", item(Material.CHEST)));
		platform.tick(5);
		assertSame(Material.HOPPER, place.getType());
		assertEquals("fast_hopper", Script.customBlock(place).name);
	}

	/** Two slabs can be in one place, and up to four candles. */
	@Test
	void nobodyPutsMoreIntoIt() throws Throwable {
		start(script -> hopper = script.customBlock("magic_slab", item(Material.OAK_SLAB)));
		steve.hand = hopper.item();
		placeAt(place);
		BlockVariables.of(place).set("owner", "Steve");
		Block normal = world.block(2, 64, 1);
		normal.setType(Material.OAK_SLAB);
		for (Block block : List.of(place, normal)) {
			for (FakeItem slab : List.of(item(Material.OAK_SLAB), (FakeItem) hopper.item())) {
				BlockPlaceEvent event = new BlockPlaceEvent(block, FakeBlocks.state(block, Material.OAK_SLAB), block, slab, player, true, EquipmentSlot.HAND);
				platform.fire(event);
				assertEquals(block == place || hopper.is(slab), event.isCancelled());
				assertEquals(block == place, hopper.is(block));
			}
		}
		assertEquals("Steve", BlockVariables.of(place).get("owner"));
	}

	/** Copper gets old, ice melts, and with an axe, players make something else of a log. */
	@Test
	void itStaysWhatItIs() throws Throwable {
		start(script -> hopper = script.customBlock("magic_copper", item(Material.COPPER_BLOCK)));
		hopper.place(place);
		Block normal = world.block(2, 64, 1);
		normal.setType(Material.COPPER_BLOCK);
		for (Block block : List.of(place, normal)) {
			for (Material now : List.of(Material.EXPOSED_COPPER, Material.COPPER_BLOCK)) {
				BlockState next = FakeBlocks.state(block, now);
				boolean stays = block == place && now == Material.EXPOSED_COPPER;
				for (Event event : List.of(new BlockFormEvent(block, next), new BlockGrowEvent(block, next), new BlockSpreadEvent(block, normal, next), new BlockFadeEvent(block, next),
						new EntityChangeBlockEvent(player, block, next.getBlockData()))) {
					platform.fire(event);
					assertEquals(stays, ((Cancellable) event).isCancelled(), event.getEventName());
				}
			}
			AnvilInventory anvil = FakeWorld.proxy(AnvilInventory.class, (_, _, _) -> block.getLocation());
			AnvilDamagedEvent damaged = new AnvilDamagedEvent(FakeWorld.proxy(InventoryView.class, (_, _, _) -> anvil), null);
			platform.fire(damaged);
			assertEquals(block == place, damaged.isCancelled());
		}
	}

	/** It's another type of block then. */
	@Test
	void aCauldronIsStillTheSameWithWaterInIt() throws Throwable {
		start(script -> hopper = script.customBlock("magic_cauldron", item(Material.CAULDRON)));
		hopper.place(place);
		place.setType(Material.WATER_CAULDRON);
		platform.tick(40);
		assertTrue(hopper.is(place));
	}

	@Test
	void aSaplingCanStillGrow() throws Throwable {
		start(script -> hopper = script.customBlock("magic_sapling", item(Material.OAK_SAPLING)));
		hopper.place(place);
		Block log = world.block(1, 65, 1);
		runtime.customBlock("magic_log", item(Material.OAK_LOG)).place(log);
		List<BlockState> tree = new ArrayList<>(List.of(FakeBlocks.state(place, Material.OAK_LOG), FakeBlocks.state(log, Material.OAK_LOG)));
		platform.fire(new StructureGrowEvent(place.getLocation(), TreeType.TREE, false, player, tree));
		assertEquals(List.of(place), tree.stream().map(BlockState::getBlock).toList());
	}

	@Test
	void waterWashesItAway() throws Throwable {
		startWithHopper();
		hopper.place(place);
		Block normal = world.block(2, 64, 1);
		for (Block block : List.of(place, normal)) {
			List<ItemStack> drops = new ArrayList<>(List.of(new FakeItem("usual")));
			platform.fire(new BlockBreakBlockEvent(block, normal, drops));
			assertEquals(block == place ? "[HOPPER]" : "[usual]", drops.toString());
		}
	}

	/** What breaks at once would be infinitely fast, and a script can't make that slower. */
	@Test
	void breakingTakesAsLongAsAlways() throws Throwable {
		startWithHopper();
		platform.blocks.breakSpeeds.putAll(Map.of(Material.HOPPER, 0.5, Material.OBSIDIAN, 0.1, Material.TORCH, Double.POSITIVE_INFINITY, Material.WALL_TORCH,
				Double.POSITIVE_INFINITY, Material.BEDROCK, 0.0));
		ScriptBlock torch = runtime.customBlock("magic_torch", item(Material.TORCH));
		ScriptBlock bedrock = runtime.customBlock("magic_bedrock", item(Material.BEDROCK));
		steve.lookingAt = place;
		List<Double> speeds = new ArrayList<>();
		for (Runnable next : List.<Runnable>of(() -> hopper.place(place), () -> hopper.like(Material.OBSIDIAN), () -> torch.place(place),
				() -> place.setBlockData(FakeWorld.data("minecraft:wall_torch[facing=east]")), () -> torch.like(Material.OBSIDIAN), () -> bedrock.place(place),
				() -> bedrock.like(Material.OBSIDIAN))) {
			next.run();
			platform.tick(1);
			speeds.add(platform.blocks.speeds.get(player));
		}
		assertEquals(List.of(1.0, 0.2, 1.0, 1.0, 1.0, 1.0, 1.0), speeds);
	}

	private void walk(double x, double y, double z) {
		Location to = world.at(x, y, z);
		platform.fire(new PlayerMoveEvent(player, steve.place, to));
		steve.place = to;
	}

	/** A slab isn't as high as a whole block, and nobody stands on top of a pressure plate. */
	@Test
	void stepsOnLowBlocksCountToo() throws Throwable {
		startWithHopper();
		platform.blocks.heights.put(Material.OAK_SLAB, 0.5);
		int x = 1;
		for (Material type : List.of(Material.OAK_SLAB, Material.STONE_PRESSURE_PLATE, Material.SLIME_BLOCK)) {
			runtime.customBlock("magic_" + type, item(type)).onStep((_, block) -> heard.add("on " + block)).place(world.block(x++, 64, 1));
		}
		walk(1.3, 64.5, 1.5);
		walk(1.7, 64.5, 1.5);
		walk(1.7, 64.8, 1.5);
		walk(2.2, 64.3, 1.5);
		assertEquals(List.of("on 1 64 1"), heard);
		walk(2.3, 64, 1.5);
		walk(2.6, 64, 1.5);
		walk(2.6, 64.4, 1.5);
		walk(2.6, 64, 1.5);
		walk(3.2, 65, 1.5);
		assertEquals(List.of("on 1 64 1", "on 2 64 1", "on 2 64 1", "on 3 64 1"), heard);
	}

	/** Even when nothing else on the server has to do with blocks. */
	@Test
	void theyAreSafeWhenTheServerStartsWithoutTheScript() throws Throwable {
		startWithHopper();
		placeAt(place);
		runtime.close();
		for (boolean isLoaded : List.of(true, false)) {
			platform.loadedChunks.clear();
			if (isLoaded) platform.loadedChunks.add(place.getChunk());
			platform.restartBlocks();
			if (!isLoaded) {
				assertFalse(platform.blocks.breakIt(player, place).isCancelled());
				platform.fire(new ChunkLoadEvent(place.getChunk(), false));
			}
			assertTrue(platform.blocks.breakIt(player, place).isCancelled());
			// And nobody makes a normal one of the item.
			assertFalse(placeAt(world.block(2, 64, 1)));
		}
		steve.hand = item(Material.HOPPER);
		assertTrue(placeAt(world.block(2, 64, 1)));
	}

	/** Someone broke it, and in the same moment a script puts a normal one there. */
	@Test
	void theNextOneInItsPlaceIsNormal() throws Throwable {
		startWithHopper();
		for (Runnable end : List.<Runnable>of(() -> platform.blocks.breakIt(player, place), this::explode,
				() -> platform.fire(new BlockDestroyEvent(place, FakeWorld.data("minecraft:air"), place.getBlockData(), 0, true)))) {
			hopper.place(place);
			end.run();
			place.setType(Material.AIR);
			platform.tick(1);
			place.setType(Material.HOPPER);
			assertFalse(hopper.is(place));
			place.setType(Material.AIR);
		}
	}

	/** Players still have the items from before. */
	@Test
	void itemsFromTheTimeWithPicturesStillWork() throws Throwable {
		start(script -> steve.hand = script.customBlock("ruby", "ruby.png").item());
		runtime.close();
		start(another(), script -> script.customBlock("ruby", item(Material.HOPPER)));
		Block stone = world.block(3, 64, 3);
		stone.setType(Material.STONE);
		assertTrue(isClickCancelled(stone));
		Block above = world.block(3, 65, 3);
		assertEquals("HOPPER ruby", above.getType() + " " + Script.customBlock(above).name);
		assertEquals(List.of("HOPPER at 3 65 3"), platform.blocks.dressed);
	}

	@Test
	void withoutItsScriptOnlyCreativeModeBreaksIt() throws Throwable {
		startWithHopper();
		placeAt(place);
		runtime.close();
		assertTrue(platform.blocks.breakIt(player, place).isCancelled());
		assertFalse(isClickCancelled(place));
		steve.mode = GameMode.CREATIVE;
		assertFalse(platform.blocks.breakIt(player, place).isCancelled());
		assertEquals(List.of(), platform.blocks.dropped);
	}

	@Test
	void itDoesThingsByItself() throws Throwable {
		startWithHopper();
		hopper.every(5, block -> heard.add("ran " + block));
		platform.tick(3);
		placeAt(place);
		platform.tick(4);
		assertEquals(List.of(), heard);
		platform.tick(1);
		assertEquals(List.of("ran 1 64 1"), heard);
		platform.tick(5);
		assertEquals(2, heard.size());
		place.setType(Material.AIR);
		platform.tick(20);
		assertEquals(2, heard.size());
	}

	/** Only the ones with a 3D model are chairs. */
	@Test
	void playersSitOnTopOfIt() throws Throwable {
		TestScript script = start(each -> hopper = each.customBlock("fast_hopper", item(Material.HOPPER)));
		hopper.place(place);
		script.sit(player, place);
		assertEquals(65, platform.spawned.getLast().place.getY(), 0.3);
	}
}
