package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.internal.ScriptClassLoader;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Own blocks that shine: there are invisible blocks with light on their sides. */
class BlockLightTest extends RunningScriptTest {
	private static final String BRIGHT = "minecraft:light[level=14,waterlogged=false]";

	@TempDir
	Path folder;
	private final FakeWorld world = new FakeWorld("world");
	private final Block place = world.block(1, 64, 1);
	private final Block above = world.block(1, 65, 1);
	private final Chunk chunk = world.chunk(0, 0);
	private ScriptBlock lamp;

	@BeforeEach
	void setUpServer() throws IOException {
		ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", folder.resolve("lamp.png").toFile());
		Files.writeString(folder.resolve("lantern.json"), "{\"elements\": []}");
		PackFolder.current = new PackFolder(folder, _ -> {});
		PackFolder.current.read();
		platform.loadedChunks.add(chunk);
	}

	@AfterEach
	void close() {
		runtime.close();
		PackFolder.current = null;
	}

	private void restart(int level) throws Throwable {
		runtime.close();
		runtime = runtime(new ScriptClassLoader(Map.of(), getClass().getClassLoader()));
		start(level);
	}

	private void start(int level) throws Throwable {
		start(script -> lamp = script.customBlock("lamp", "lamp.png").light(level));
	}

	private static String at(Block block) {
		return block.getBlockData().getAsString();
	}

	/** How many places have a light now. */
	private long lights() {
		return world.blocks.values().stream().filter(type -> type == Material.LIGHT).count();
	}

	@Test
	void itsSidesShine() throws Throwable {
		start(15);
		Block ground = world.block(1, 63, 1);
		ground.setType(Material.STONE);
		lamp.place(place);
		for (BlockFace side : List.of(BlockFace.UP, BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) assertEquals(BRIGHT, at(place.getRelative(side)));
		assertSame(Material.STONE, ground.getType());
		assertEquals(5, lights());
		assertEquals("Its light can't be 16. Use a number from 1 to 15.", assertThrows(IllegalArgumentException.class, () -> lamp.light(16)).getMessage());
	}

	@Test
	void theLightGoesWithTheLamp() throws Throwable {
		start(15);
		platform.tick(1);
		lamp.place(place);
		FakeSender steve = FakeSender.player("Steve");
		steve.mode = GameMode.CREATIVE;
		platform.fire(new BlockBreakEvent(place, steve.player()));
		place.setType(Material.AIR);
		platform.tick(1);
		assertEquals(0, lights());
		assertEquals("minecraft:air", at(above));
		assertEquals("{}", chunk.getPersistentDataContainer().toString());

		// By something that nobody hears about.
		lamp.place(place);
		assertEquals(6, lights());
		place.setType(Material.STONE);
		platform.tick(20);
		assertEquals(0, lights());
	}

	@Test
	void whenThereIsRoomAgainItComesBack() throws Throwable {
		start(15);
		lamp.place(place);
		above.setType(Material.STONE);
		platform.tick(20);
		assertSame(Material.STONE, above.getType());
		above.setType(Material.AIR);
		platform.tick(20);
		assertEquals(BRIGHT, at(above));
	}

	/** Like in a floor with a carpet on it. */
	@Test
	void itShinesThroughSomeThings() throws Throwable {
		start(15);
		platform.blocks.clear.add(Material.WHITE_CARPET);
		above.setType(Material.WHITE_CARPET);
		Block higher = world.block(1, 66, 1);
		lamp.place(place);
		assertSame(Material.WHITE_CARPET, above.getType());
		assertEquals("minecraft:light[level=13,waterlogged=false]", at(higher));
		above.setType(Material.AIR);
		platform.tick(120);
		assertEquals(BRIGHT, at(above));
		assertSame(Material.AIR, higher.getType());
		above.setType(Material.STONE);
		platform.tick(120);
		assertSame(Material.AIR, higher.getType());
	}

	@Test
	void lampsShareTheirLight() throws Throwable {
		start(script -> {
			lamp = script.customBlock("lamp", "lamp.png").light(15);
			script.customBlock("candle", "lamp.png").light(5);
		});
		ScriptBlock candle = Script.customBlock("candle");
		Block between = world.block(2, 64, 1);
		Block next = world.block(3, 64, 1);
		candle.place(next);
		assertEquals("minecraft:light[level=4,waterlogged=false]", at(between));
		lamp.place(place);
		assertEquals(BRIGHT, at(between));
		place.setType(Material.AIR);
		platform.tick(20);
		assertEquals("minecraft:light[level=4,waterlogged=false]", at(between));
		// The place of the other one is only dark now.
		candle.place(place);
		lamp.place(place);
		candle.place(place);
		assertEquals("minecraft:light[level=4,waterlogged=false]", at(above));
	}

	@Test
	void waterStaysWater() throws Throwable {
		start(15);
		above.setBlockData(FakeWorld.data("minecraft:water[level=0]"));
		Block river = world.block(2, 64, 1);
		river.setBlockData(FakeWorld.data("minecraft:water[level=3]"));
		lamp.place(place);
		assertEquals("minecraft:light[level=14,waterlogged=true]", at(above));
		assertEquals("minecraft:water[level=3]", at(river));
		place.setType(Material.AIR);
		platform.tick(20);
		assertEquals("minecraft:water[level=0]", at(above));
		assertEquals(0, lights());
	}

	@Test
	void lightsOfOthersStay() throws Throwable {
		start(15);
		above.setBlockData(FakeWorld.data("minecraft:light[level=9,waterlogged=false]"));
		lamp.place(place);
		platform.tick(120);
		assertEquals("minecraft:light[level=9,waterlogged=false]", at(above));
		place.setType(Material.AIR);
		platform.tick(120);
		assertEquals("minecraft:light[level=9,waterlogged=false]", at(above));
		assertEquals(1, lights());
	}

	/** Nobody else would take them away again. */
	@Test
	void itKnowsTheOnesThatCameWithABuilding() throws Throwable {
		start(15);
		platform.tick(1);
		place.setBlockData(lamp.data());
		above.setBlockData(FakeWorld.data(BRIGHT));
		platform.tick(120);
		assertEquals(6, lights());
		place.setType(Material.AIR);
		platform.tick(20);
		assertEquals(0, lights());
	}

	@Test
	void theScriptCanChangeItsMind() throws Throwable {
		start(15);
		lamp.place(place);
		restart(10);
		platform.tick(1);
		assertEquals("minecraft:light[level=9,waterlogged=false]", at(above));
		runtime.close();
		// Its script has a mistake. That's no reason to turn off the light.
		platform.fire(new ChunkLoadEvent(chunk, false));
		platform.tick(300);
		assertEquals(6, lights());
		runtime = runtime(new ScriptClassLoader(Map.of(), getClass().getClassLoader()));
		start(script -> script.customBlock("lamp", "lamp.png"));
		platform.tick(1);
		assertEquals(0, lights());
	}

	@Test
	void oneWithA3dModelShinesToo() throws Throwable {
		start(script -> lamp = script.customBlock("lantern", "lantern.json").solid(false).light(15));
		lamp.place(place);
		assertEquals(6, lights());
		assertTrue(lamp.is(place));
		place.setType(Material.AIR);
		platform.tick(20);
		assertEquals(0, lights());
	}

	/** The light would stay behind. */
	@Test
	void pistonsDontMoveIt() throws Throwable {
		start(15);
		lamp.place(place);
		BlockPistonExtendEvent push = new BlockPistonExtendEvent(world.block(0, 64, 1), List.of(place), BlockFace.EAST);
		platform.fire(push);
		assertTrue(push.isCancelled());
	}

	@Test
	void theWorldHasAnEnd() throws Throwable {
		start(15);
		Block highest = world.block(1, 319, 1);
		lamp.place(highest);
		assertEquals(5, lights());
		assertSame(Material.AIR, world.block(1, 320, 1).getType());
	}
}
