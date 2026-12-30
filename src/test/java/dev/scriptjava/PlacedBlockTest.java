package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.internal.ScriptClassLoader;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Own blocks that do something by themselves, wherever they come from. */
class PlacedBlockTest extends RunningScriptTest {
	@TempDir
	Path folder;
	private final FakeWorld world = new FakeWorld("world");
	private final Block place = world.block(1, 64, 1);
	private final Chunk chunk = world.chunk(0, 0);
	private ScriptBlock ruby;

	@BeforeEach
	void setUpServer() throws IOException {
		for (String name : List.of("ruby", "front")) {
			ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", folder.resolve(name + ".png").toFile());
		}
		Files.writeString(folder.resolve("chair.json"), "{\"elements\": []}");
		PackFolder.current = new PackFolder(folder, _ -> {});
		PackFolder.current.read();
		platform.loadedChunks.add(chunk);
	}

	@AfterEach
	void close() {
		runtime.close();
		PackFolder.current = null;
	}

	/** Like after someone saved the script. */
	private void restart(Consumer<TestScript> onLoad) throws Throwable {
		runtime.close();
		runtime = runtime(new ScriptClassLoader(Map.of(), getClass().getClassLoader()));
		start(onLoad);
	}

	/** Each one says where it is, every 5 ticks. */
	private void startWithRuby() throws Throwable {
		start(this::ruby);
	}

	private void ruby(TestScript script) {
		ruby = script.customBlock("ruby", "ruby.png").every(5, block -> heard.add("ruby " + block));
	}

	@Test
	void itRunsAgainAndAgain() throws Throwable {
		startWithRuby();
		platform.tick(3);
		ruby.place(place);
		platform.tick(4);
		assertEquals(List.of(), heard);
		platform.tick(1);
		assertEquals(List.of("ruby 1 64 1"), heard);
		platform.tick(5);
		assertEquals(List.of("ruby 1 64 1", "ruby 1 64 1"), heard);
		place.setType(Material.AIR);
		platform.tick(300);
		assertEquals(2, heard.size());
	}

	@Test
	void playersCanPlaceIt() throws Throwable {
		startWithRuby();
		platform.tick(3);
		FakeSender steve = FakeSender.player("Steve");
		steve.place = world.at(4.5, 64, 4.5);
		steve.hand = ruby.item();
		platform.fire(new PlayerInteractEvent(steve.player(), Action.RIGHT_CLICK_BLOCK, steve.hand, place, BlockFace.UP, EquipmentSlot.HAND));
		assertTrue(ruby.is(place));
		platform.tick(4);
		assertEquals(List.of(), heard);
		platform.tick(1);
		assertEquals(List.of("ruby 1 64 1"), heard);
	}

	/** Like with /setblock, or when it's in a building that another plugin puts there. */
	@Test
	void itFindsTheOthers() throws Throwable {
		startWithRuby();
		platform.tick(1);
		place.setBlockData(ruby.data());
		world.block(1, 64, 2).setBlockData(ruby.data());
		platform.tick(50);
		assertEquals(List.of(), heard);
		platform.tick(60);
		heard.clear();
		platform.tick(10);
		// Not in the same moment, but as often as all others.
		assertEquals(2, heard.stream().filter("ruby 1 64 1"::equals).count());
		assertEquals(2, heard.stream().filter("ruby 1 64 2"::equals).count());
		heard.clear();
		platform.tick(1);
		assertTrue(heard.size() < 2);
	}

	@Test
	void itStopsWithItsPartOfTheWorld() throws Throwable {
		platform.loadedChunks.clear();
		startWithRuby();
		place.setBlockData(ruby.data());
		platform.tick(200);
		assertEquals(List.of(), heard);
		platform.fire(new ChunkLoadEvent(chunk, false));
		platform.tick(5);
		assertEquals(1, heard.size());
		platform.isLoaded = false;
		platform.tick(20);
		platform.isLoaded = true;
		platform.tick(20);
		assertEquals(1, heard.size());
		platform.fire(new ChunkLoadEvent(chunk, false));
		platform.tick(5);
		assertEquals(2, heard.size());
	}

	/** Nobody is close enough to take what a machine makes, so there would be more and more of it. */
	@Test
	void itSleepsWithoutPlayers() throws Throwable {
		startWithRuby();
		ruby.place(place);
		platform.blocks.asleep.add(place);
		platform.tick(12);
		assertEquals(List.of(), heard);
		platform.blocks.asleep.clear();
		platform.tick(3);
		assertEquals(1, heard.size());
	}

	@Test
	void savingTheScriptDoesntStartTheTimeAgain() throws Throwable {
		startWithRuby();
		ruby.place(place);
		platform.tick(3);
		restart(this::ruby);
		platform.tick(1);
		assertEquals(List.of(), heard);
		platform.tick(1);
		assertEquals(List.of("ruby 1 64 1"), heard);
		restart(script -> script.customBlock("ruby", "ruby.png"));
		platform.tick(20);
		assertEquals(1, heard.size());
		assertEquals(List.of(), platform.logged());
	}

	@Test
	void itsCodeCanPutSomethingElseThere() throws Throwable {
		start(script -> {
			ruby = script.customBlock("plant", "ruby.png").every(4, block -> {
				heard.add("grows " + block);
				Script.customBlock("ripe").place(block);
			}).every(6, _ -> heard.add("still a plant"));
			script.customBlock("ripe", "ruby.png").every(4, block -> heard.add("ripe " + block));
		});
		ruby.place(place);
		platform.tick(4);
		assertEquals(List.of("grows 1 64 1"), heard);
		platform.tick(3);
		assertEquals(1, heard.size());
		platform.tick(5);
		assertEquals(List.of("grows 1 64 1", "ripe 1 64 1", "ripe 1 64 1"), heard);
	}

	@Test
	void mistakesDontStopIt() throws Throwable {
		start(script -> ruby = script.customBlock("ruby", "ruby.png").every(5, block -> {
			heard.add("ruby");
			throw new IllegalStateException("Oh no");
		}));
		ruby.place(place);
		platform.tick(10);
		assertEquals(2, heard.size());
		assertTrue(platform.logged().getFirst().contains("Oh no"), platform.logged().toString());
	}

	@Test
	void oneWithA3dModelCanDoItToo() throws Throwable {
		start(script -> ruby = script.customBlock("chair", "chair.json").every(5, block -> heard.add("chair " + block)));
		ruby.place(place);
		platform.tick(5);
		assertEquals(List.of("chair 1 64 1"), heard);
		// The server starts again, and it's in the world already.
		runtime.close();
		platform.restartBlocks();
		runtime = runtime(new ScriptClassLoader(Map.of(), getClass().getClassLoader()));
		start(script -> script.customBlock("chair", "chair.json").every(5, block -> heard.add("chair again " + block)));
		platform.tick(6);
		assertEquals("chair again 1 64 1", heard.getLast());
	}

	/** Most servers don't need it. */
	@Test
	void itOnlyLooksForThemWhenItHasTo() throws Throwable {
		start(script -> script.customBlock("ruby", "ruby.png"));
		platform.tick(300);
		platform.fire(new ChunkLoadEvent(chunk, false));
		platform.tick(5);
		assertEquals(0, platform.blocks.searches);
	}

	/** Without that, everyone would have to place them again. */
	@Test
	void theyChangeWithTheirScript() throws Throwable {
		start(script -> ruby = script.customBlock("oven", "ruby.png").front("front.png"));
		ruby.place(place, BlockFace.EAST);
		String before = place.getBlockData().getAsString();
		Block far = world.block(100, 64, 1);
		ruby.place(far, BlockFace.WEST);

		restart(script -> ruby = script.customBlock("oven", "chair.json"));
		platform.tick(1);
		assertSame(Material.BARRIER, place.getType());
		assertTrue(ruby.is(place));
		assertSame(BlockFace.EAST, platform.blocks().models.frontAt(place));
		// The other one isn't loaded yet.
		assertFalse(ruby.is(far) && far.getType() == Material.BARRIER);
		platform.fire(new ChunkLoadEvent(far.getChunk(), false));
		platform.tick(1);
		assertSame(BlockFace.WEST, platform.blocks().models.frontAt(far));

		restart(script -> ruby = script.customBlock("oven", "ruby.png").front("front.png"));
		platform.tick(1);
		assertEquals(before, place.getBlockData().getAsString());
		assertTrue(ruby.is(place));
		assertFalse(ruby.is(world.block(1, 65, 1)));
		assertTrue(platform.spawned.stream().noneMatch(display -> display.there));
	}
}
