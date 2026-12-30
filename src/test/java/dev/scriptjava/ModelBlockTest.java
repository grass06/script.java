package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import dev.scriptjava.internal.ScriptClassLoader;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Marker;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.BlockVector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Own blocks with a 3D model: a barrier, and an item in the same place that looks like it. */
class ModelBlockTest extends RunningScriptTest {
	@TempDir
	Path folder;
	private final FakeWorld world = new FakeWorld("world");
	private final FakeSender steve = FakeSender.player("Steve");
	private final Player player = steve.player();
	private final Block place = world.block(1, 64, 1);
	private ScriptBlock chair;

	@BeforeEach
	void setUpServer() throws IOException {
		ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", folder.resolve("ruby.png").toFile());
		Files.writeString(folder.resolve("chair.json"), "{\"elements\": []}");
		PackFolder.current = new PackFolder(folder, _ -> {});
		PackFolder.current.read();
		platform.online.add(player);
		steve.place = world.at(1.5, 64, 4.5);
	}

	@AfterEach
	void close() {
		runtime.close();
		PackFolder.current = null;
	}

	private void startWithChair() throws Throwable {
		start(script -> chair = script.customBlock("chair", "chair.json", "<gold>Chair"));
	}

	private ScriptRuntime another() {
		return runtime(new ScriptClassLoader(Map.of(), getClass().getClassLoader()));
	}

	private static String error(Runnable code) {
		return assertThrows(RuntimeException.class, code::run).getMessage();
	}

	/** What players see now, like "script.java:block/chair at 1.5 64.5 1.5 turned 180". */
	private List<String> seen() {
		return platform.spawned.stream().filter(entity -> entity.there && entity.entity() instanceof ItemDisplay).map(entity -> {
			assertEquals(false, entity.changes.get("setPersistent"));
			return ((FakeItem) entity.changes.get("setItemStack")).look + " at " + entity.place.getX() + " " + entity.place.getY() + " " + entity.place.getZ()
					+ " turned " + Math.round(entity.place.getYaw());
		}).toList();
	}

	@Test
	void itsABarrierThatLooksLikeTheModel() throws Throwable {
		startWithChair();
		chair.place(place);
		assertSame(Material.BARRIER, place.getType());
		assertTrue(chair.is(place));
		assertSame(chair, Script.customBlock(place));
		assertEquals(List.of("script.java:block/chair at 1.5 64.5 1.5 turned 180"), seen());
		Block next = world.block(-2, -5, 1);
		chair.place(next, BlockFace.EAST);
		assertEquals("script.java:block/chair at -1.5 -4.5 1.5 turned 270", seen().getLast());
		assertEquals("The front can only look to the NORTH, EAST, SOUTH or WEST, not UP.", error(() -> chair.place(next, BlockFace.UP)));
		platform.tick(5);
		assertEquals(2, seen().size());
		Block barrier = world.block(5, 64, 5);
		barrier.setType(Material.BARRIER);
		assertNull(Script.customBlock(barrier));
		assertEquals("script.java:block/chair", ((FakeItem) chair.item()).look.toString());
	}

	@Test
	void playersPlaceIt() throws Throwable {
		startWithChair();
		chair.onPlace((who, block) -> heard.add(who.getName() + " placed " + block + " " + chair.is(block)));
		steve.hand = chair.item(3);
		steve.place.setYaw(0);
		Block ground = world.block(5, 63, 5);
		ground.setType(Material.STONE);
		rightClick(ground);
		assertEquals(List.of("Steve placed 5 64 5 true"), heard);
		// At the same time, or players would see nothing for a moment. Its front looks at Steve.
		assertEquals(List.of("script.java:block/chair at 5.5 64.5 5.5 turned 180"), seen());
		runtime.listen(BlockPlaceEvent.class, EventPriority.NORMAL, event -> event.setCancelled(true));
		rightClick(world.block(5, 64, 5));
		Block above = world.block(5, 65, 5);
		assertSame(Material.AIR, above.getType());
		above.setType(Material.BARRIER);
		assertNull(Script.customBlock(above));
		assertEquals(1, seen().size());
		assertEquals(2, steve.hand.getAmount());
	}

	private void rightClick(Block block) {
		platform.fire(new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, steve.hand, block, BlockFace.UP, EquipmentSlot.HAND));
	}

	@Test
	void theModelStaysWithItsBlock() throws Throwable {
		startWithChair();
		chair.place(place);
		platform.spawned.getFirst().there = false;
		platform.tick(1);
		assertEquals(1, seen().size(), "someone used /kill");
		place.setType(Material.AIR);
		platform.tick(1);
		assertEquals(List.of(), seen());
		place.setType(Material.BARRIER);
		platform.tick(1);
		assertNull(Script.customBlock(place));
		assertEquals(List.of(), seen());
	}

	@Test
	void anotherOneCanTakeItsPlace() throws Throwable {
		start(script -> {
			script.customBlock("chair", "chair.json").place(place);
			script.customBlock("table", "chair.json").place(place);
		});
		assertEquals("table", Script.customBlock(place).name);
		assertEquals(List.of("script.java:block/table at 1.5 64.5 1.5 turned 180"), seen());
	}

	private boolean breaksAtOnce() {
		BlockDamageEvent event = new BlockDamageEvent(player, place, BlockFace.UP, null, false);
		platform.fire(event);
		return event.getInstaBreak();
	}

	/** Nobody can dig a barrier, and the game of a player wouldn't show how far they are. */
	@Test
	void oneClickBreaksIt() throws Throwable {
		startWithChair();
		assertFalse(breaksAtOnce());
		chair.place(place);
		assertTrue(breaksAtOnce());
		steve.lookingAt = place;
		platform.tick(1);
		assertEquals(1, platform.blocks.speeds.get(player));
		platform.fire(new PlayerInteractEvent(player, Action.LEFT_CLICK_BLOCK, null, place, BlockFace.UP, EquipmentSlot.HAND));
		assertEquals(1, platform.blocks.speeds.get(player));

		platform.fire(new BlockBreakEvent(place, player));
		assertEquals(List.of("chair at 1 64 1"), platform.blocks.dropped.stream().map(text -> text.replaceFirst(".*Chair", "chair")).toList());
		assertEquals(List.of("broken OAK_PLANKS at 1 64 1"), platform.blocks.sounds);
		assertEquals(1, platform.blocks.crumbled);
		platform.blocks.breakSpeeds.put(Material.BEDROCK, 0.0);
		chair.like(Material.BEDROCK);
		assertFalse(breaksAtOnce());
	}

	@Test
	void itStaysWithoutItsScript() throws Throwable {
		startWithChair();
		chair.place(place);
		runtime.close();
		platform.tick(5);
		assertEquals(1, seen().size());
		assertNull(Script.customBlock(place));
		assertFalse(breaksAtOnce());
		BlockBreakEvent event = new BlockBreakEvent(place, player);
		platform.fire(event);
		assertTrue(event.isCancelled());
		steve.mode = GameMode.CREATIVE;
		event = new BlockBreakEvent(place, player);
		platform.fire(event);
		assertFalse(event.isCancelled());
	}

	@Test
	void itsThereAgainAfterARestart() throws Throwable {
		startWithChair();
		chair.place(place, BlockFace.WEST);
		runtime.close();
		platform.blocks().close();
		assertEquals(List.of(), seen());

		platform.loadedChunks.add(place.getChunk());
		platform.restartBlocks();
		platform.tick(1);
		assertEquals(List.of("script.java:block/chair at 1.5 64.5 1.5 turned 90"), seen());
		assertNull(Script.customBlock(place));
		start(another(), script -> chair = script.customBlock("chair", "chair.json"));
		assertTrue(chair.is(place));

		// When that part of the world is loaded again soon, everything that was in there comes back.
		platform.fire(new ChunkUnloadEvent(place.getChunk()));
		assertEquals(List.of(), seen());
		platform.isLoaded = false;
		platform.tick(1);
		platform.isLoaded = true;
		platform.tick(1);
		assertEquals(List.of(), seen());
		platform.fire(new ChunkLoadEvent(place.getChunk(), false));
		platform.tick(1);
		assertEquals(1, seen().size());
	}

	@Test
	void areasKeepIt() throws Throwable {
		start(script -> {
			chair = script.customBlock("chair", "chair.json");
			Area area = script.area(world.at(0, 60, 0), world.at(1, 60, 1));
			area.fill(chair);
			for (Block block : area.blocks()) assertTrue(chair.is(block));
		});
		assertEquals(4, seen().size());
		// With area.save, its file knows them too.
		chair.place(world.block(-3, 60, 0), BlockFace.SOUTH);
		FakeData file = new FakeData();
		BlockVector size = new BlockVector(4, 1, 1);
		platform.blocks().models.save(file.container(), world.at(-3, 60, 0), size);
		assertEquals("{script.java:model/0_0_0=chair south, script.java:model/3_0_0=chair north}", sorted(file));

		// There's one in the way that wasn't there before, and one is gone.
		for (int x : new int[] {-3, 0}) world.block(x, 60, 0).setType(Material.AIR);
		chair.place(world.block(-2, 60, 0));
		platform.tick(1);
		platform.blocks().models.forget(world.at(-3, 60, 0), size);
		for (int x : new int[] {-3, -2, 0}) world.block(x, 60, 0).setType(Material.BARRIER);
		platform.blocks().models.restore(file.container(), world.at(-3, 60, 0));
		platform.tick(1);
		assertTrue(chair.is(world.block(-3, 60, 0)));
		assertFalse(chair.is(world.block(-2, 60, 0)));
		assertTrue(chair.is(world.block(0, 60, 0)));
		assertTrue(seen().contains("script.java:block/chair at -2.5 60.5 0.5 turned 0"), seen().toString());
		assertEquals(5, seen().size());
	}

	private static String sorted(FakeData data) {
		return List.of(data.container().toString().replaceAll("[{}]", "").split(", ")).stream().sorted().toList().toString().replace('[', '{').replace(']', '}');
	}

	@Test
	void itsNoPictureAndNoBlockData() throws Throwable {
		start(script -> {
			chair = script.customBlock("chair", "chair.json");
			assertEquals("chair.json is a 3D model, and that's always the whole block. Say it in customBlock.",
					error(() -> script.customBlock("ruby", "ruby.png").top("chair.json")));
			assertEquals("The block 'chair' has a 3D model, so it can't have a picture for only one side.", error(() -> chair.front("ruby.png")));
			assertEquals("The block 'chair' has a 3D model, and that's more than block data. Put it somewhere with place(block).", error(() -> chair.data()));
			assertEquals("The block 'chair' has a 3D model, so it can't be turned() too.", error(() -> chair.turned()));
			assertEquals("The block 'chair' has a 3D model, so the ground can't be made of it. It can stand on it, with scatter.",
					error(() -> script.terrain().ground(chair)));
		});
		// It doesn't take the place of one with pictures.
		assertEquals(List.of(), platform.blocks().known().stream().filter(known -> known.name().equals("chair")).findFirst().orElseThrow().kinds());
	}

	private void startWithFern() throws Throwable {
		start(script -> {
			chair = script.customBlock("fern", "chair.json").solid(false);
			assertEquals("The block 'ruby' has no 3D model, so it's always solid.", error(() -> script.customBlock("ruby", "ruby.png").solid(false)));
		});
	}

	@Test
	void playersCanWalkThroughIt() throws Throwable {
		startWithFern();
		chair.place(place, BlockFace.EAST);
		assertSame(Material.STRUCTURE_VOID, place.getType());
		assertTrue(chair.is(place));
		platform.tick(1);
		assertEquals(List.of("script.java:block/fern at 1.5 64.5 1.5 turned 270"), seen());
		assertTrue(breaksAtOnce());

		BlockPistonExtendEvent push = new BlockPistonExtendEvent(world.block(0, 64, 1), List.of(place), BlockFace.EAST);
		platform.fire(push);
		assertTrue(push.isCancelled());
		chair.like(Material.BEDROCK);
		platform.blocks.breakSpeeds.put(Material.BEDROCK, 0.0);
		BlockDamageEvent dig = new BlockDamageEvent(player, place, BlockFace.UP, null, false);
		platform.fire(dig);
		assertTrue(dig.isCancelled());

		platform.loadedChunks.add(place.getChunk());
		runtime.close();
		platform.blocks().close();
		platform.restartBlocks();
		platform.tick(1);
		assertEquals(1, seen().size());
		place.setType(Material.BARRIER);
		platform.tick(1);
		assertEquals(List.of(), seen());
	}

	/** The server says that structure void can be replaced, like grass. */
	@Test
	void otherBlocksDontTakeItsPlace() throws Throwable {
		startWithFern();
		chair.place(place);
		BlockData stone = FakeWorld.data("minecraft:stone");
		assertFalse(platform.blocks.place(player, place, place, stone, null, EquipmentSlot.HAND));
		assertTrue(chair.is(place));
		steve.hand = chair.item(3);
		rightClick(place);
		assertTrue(chair.is(world.block(1, 65, 1)));
		world.block(1, 63, 1).setType(Material.STONE);
		rightClick(world.block(1, 63, 1));
		assertEquals(2, steve.hand.getAmount(), "there's one already");
		assertEquals(2, seen().size());
		world.block(5, 64, 5).setType(Material.STRUCTURE_VOID);
		assertTrue(platform.blocks.place(player, world.block(5, 64, 5), place, stone, null, EquipmentSlot.HAND));
	}

	/** The server leaves structure void out of its files. */
	@Test
	void areasKeepItToo() throws Throwable {
		startWithFern();
		chair.place(place);
		FakeData file = new FakeData();
		BlockVector size = new BlockVector(2, 2, 2);
		platform.blocks().models.save(file.container(), world.at(0, 64, 0), size);
		assertEquals("{script.java:model/1_0_1=fern north soft}", file.container().toString());
		place.setType(Material.AIR);
		platform.tick(1);
		platform.blocks().models.restore(file.container(), world.at(0, 64, 0));
		assertTrue(chair.is(place));
		assertEquals(1, seen().size());
	}

	/** Or someone who tries things out would think that it doesn't work. */
	@Test
	void theScriptCanChangeItsMind() throws Throwable {
		startWithFern();
		chair.place(place, BlockFace.WEST);
		runtime.close();
		start(another(), script -> chair = script.customBlock("fern", "chair.json"));
		platform.tick(2);
		assertSame(Material.BARRIER, place.getType());
		assertEquals(List.of("script.java:block/fern at 1.5 64.5 1.5 turned 90"), seen());

		// The next time, that part of the world isn't loaded.
		platform.fire(new ChunkUnloadEvent(place.getChunk()));
		chair.script.close();
		start(another(), script -> chair = script.customBlock("fern", "chair.json").solid(false));
		platform.tick(2);
		platform.fire(new ChunkLoadEvent(place.getChunk(), false));
		platform.tick(1);
		assertSame(Material.STRUCTURE_VOID, place.getType());
		assertTrue(chair.is(place));
		assertEquals(1, seen().size());
	}

	/** Its chunk can't remember it before it's loaded. */
	@Test
	void newPartsOfWorldsCanHaveIt() throws Throwable {
		startWithChair();
		LimitedRegion region = FakeWorld.proxy(LimitedRegion.class, (_, method, args) -> switch (method.getName()) {
			case "isInRegion" -> true;
			case "getWorld" -> world.world();
			case "getBlockData" -> world.block((int) args[0], (int) args[1], (int) args[2]).getBlockData();
			case "setType" -> {
				world.block((int) args[0], (int) args[1], (int) args[2]).setType((Material) args[3]);
				yield null;
			}
			case "setBlockData" -> {
				world.block((int) args[0], (int) args[1], (int) args[2]).setBlockData((BlockData) args[3]);
				yield null;
			}
			case "spawn" -> platform.spawn((Location) args[0], Marker.class, marker -> ((Consumer<Object>) args[2]).accept(marker));
			default -> throw new UnsupportedOperationException(method.toString());
		});
		new Spot(region, new Random(), 0, 64, 0).set(1, 0, 1, chair, BlockFace.EAST);
		assertSame(Material.BARRIER, place.getType());
		FakeEntity marker = platform.spawned.getFirst();

		// First its part of the world is only there for a moment.
		platform.fire(new EntityAddToWorldEvent(marker.entity(), world.world()));
		marker.there = false;
		platform.tick(1);
		assertEquals(List.of(), seen());
		marker.there = true;
		platform.fire(new EntityAddToWorldEvent(marker.entity(), world.world()));
		platform.tick(1);
		assertTrue(chair.is(place));
		assertEquals(List.of("script.java:block/chair at 1.5 64.5 1.5 turned 270"), seen());
		assertFalse(marker.there);
	}

	@Test
	void itsScriptCanReplaceItInItsOwnEvents() throws Throwable {
		startWithChair();
		List<Block> turned = new ArrayList<>();
		chair.onPlace((_, block) -> {
			block.setType(Material.OAK_STAIRS);
			turned.add(block);
		});
		steve.hand = chair.item();
		Block ground = world.block(5, 63, 5);
		ground.setType(Material.STONE);
		rightClick(ground);
		assertEquals(1, turned.size());
		assertSame(Material.OAK_STAIRS, turned.getFirst().getType());
		assertEquals(List.of(), seen());
	}
}
