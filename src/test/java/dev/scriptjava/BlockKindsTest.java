package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.BlockKinds.Known;
import dev.scriptjava.BlockKinds.Look;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The file that remembers which kind of mushroom block stands for which own block. */
class BlockKindsTest {
	private static final Look RUBY = new Look("ruby.png", null, null, null);
	private static final String FIRST = "minecraft:red_mushroom_block[down=true,east=false,north=false,south=false,up=false,west=false]";

	@TempDir
	Path folder;
	private Path file;
	private BlockKinds kinds;

	@BeforeEach
	void setUp() {
		file = folder.resolve("blocks.yml");
		kinds = read();
	}

	private BlockKinds read() {
		BlockKinds read = new BlockKinds(file);
		read.read();
		return read;
	}

	/** Like "UD-E--": the sides that are closed. */
	private static String sides(String kind) {
		return Stream.of("up", "down", "north", "east", "south", "west")
				.map(side -> kind.contains(side + "=true") ? side.substring(0, 1).toUpperCase() : "-").collect(Collectors.joining());
	}

	/** Giant mushrooms in the world, what players place, and the buildings of the game. They'd turn into own blocks. */
	@Test
	void theGameNeverUsesThem() {
		List<String> all = BlockKinds.FREE;
		assertEquals(82, new HashSet<>(all).size());
		assertEquals(82, all.size());
		assertEquals(FIRST, all.getFirst());
		for (String kind : all) {
			// Mushrooms that grew are open at the bottom, and what players place is closed everywhere.
			assertEquals('D', sides(kind).charAt(1), kind);
			assertFalse(sides(kind).equals("UDNESW"), kind);
		}
		List<String> inBuildings = Stream.of("brown_mushroom_block UD----", "brown_mushroom_block UD---W", "brown_mushroom_block UD--S-",
				"brown_mushroom_block UD--SW", "brown_mushroom_block UD-E--", "brown_mushroom_block UD-ES-", "brown_mushroom_block UDN---",
				"brown_mushroom_block UDN--W", "brown_mushroom_block UDNE--", "mushroom_stem -DNESW", "red_mushroom_block UD----").toList();
		for (String kind : all) assertFalse(inBuildings.contains(kind.substring(10, kind.indexOf('[')) + " " + sides(kind)), kind);
	}

	@Test
	void aBlockKeepsItsKind() throws IOException {
		assertTrue(kinds.put("ruby_ore", RUBY));
		assertFalse(kinds.put("ruby_ore", RUBY));
		assertTrue(kinds.put("crate", new Look("side.png", "top.png", null, null)));
		assertEquals(List.of(FIRST), kinds.get("ruby_ore").kinds());
		assertEquals("ruby_ore", kinds.at(FIRST).name());
		assertNull(kinds.at("minecraft:stone"));
		assertNull(kinds.get("moon"));

		BlockKinds later = read();
		assertEquals(List.copyOf(kinds.all()), List.copyOf(later.all()));
		assertFalse(later.put("ruby_ore", RUBY));
		// Another picture is no other block.
		assertTrue(later.put("ruby_ore", new Look("new.png", null, null, null)));
		assertEquals(new Known("ruby_ore", List.of(FIRST), new Look("new.png", null, null, null)), read().get("ruby_ore"));
	}

	@Test
	void theFileIsEasyToRead() throws IOException {
		assertFalse(Files.exists(file));
		kinds.put("ruby_ore", RUBY);
		String text = Files.readString(file);
		assertTrue(text.startsWith("# The own blocks of scripts."), text);
		assertEquals("""
				ruby_ore:
				  kinds:
				  - minecraft:red_mushroom_block[down=true,east=false,north=false,south=false,up=false,west=false]
				  pictures:
				    side: ruby.png
				""", text.lines().filter(line -> !line.startsWith("#")).collect(Collectors.joining("\n", "", "\n")));
	}

	/** It looks different, but it's still one block. */
	@Test
	void itRemembersWhatIsTurned() throws IOException {
		Look turned = new Look("ruby.png", null, null, null, true);
		assertTrue(kinds.put("ruby_ore", RUBY));
		assertTrue(kinds.put("ruby_ore", turned));
		assertTrue(Files.readString(file).endsWith("    side: ruby.png\n  turned: true\n"), Files.readString(file));
		assertEquals(new Known("ruby_ore", List.of(FIRST), turned), read().get("ruby_ore"));
		assertFalse(read().put("ruby_ore", turned));
	}

	@Test
	void blocksWithAFrontHaveFour() {
		kinds.put("oven", new Look("side.png", null, null, null));
		kinds.put("ruby_ore", RUBY);
		String before = kinds.get("oven").kinds().getFirst();
		kinds.put("oven", new Look("side.png", null, null, "front.png"));
		List<String> four = kinds.get("oven").kinds();
		assertEquals(4, new HashSet<>(four).size());
		// The ones that are in the world already look to the north now.
		assertEquals(before, four.getFirst());
		for (String kind : four) assertEquals("oven", kinds.at(kind).name());
		assertEquals("ruby_ore", kinds.at(kinds.get("ruby_ore").kinds().getFirst()).name());
		// They can still be in the world.
		kinds.put("oven", new Look("side.png", null, null, null));
		assertEquals(four, kinds.get("oven").kinds());
	}

	@Test
	void aModelNeedsNone() {
		assertTrue(kinds.put("chair", new Look("furniture/Chair.JSON", null, null, null)));
		assertEquals(List.of(), kinds.get("chair").kinds());
		assertEquals(List.copyOf(kinds.all()), List.copyOf(read().all()));
		kinds.put("ruby_ore", RUBY);
		assertEquals(List.of(FIRST), kinds.get("ruby_ore").kinds());
	}

	@Test
	void thereIsntRoomForMore() {
		for (int i = 0; i < 82; i++) kinds.put("block" + i, RUBY);
		String message = assertThrows(IllegalStateException.class, () -> kinds.put("moon", RUBY)).getMessage();
		assertEquals("There's no room for the block 'moon'. Minecraft has 82 kinds that own blocks can use, and one with a front needs 4. All of them"
				+ " are taken in plugins/script.java/blocks.yml. Stop the server and delete the ones there that nobody needs any more.", message);
		assertNull(read().get("moon"));
		assertThrows(IllegalStateException.class, () -> kinds.put("block0", new Look("side.png", null, null, "front.png")));
		assertEquals(1, kinds.get("block0").kinds().size());
	}

	/** Without it, nobody would know any more which block in the world is which. */
	@Test
	void aBrokenFileStaysAsItIs() throws IOException {
		Files.writeString(file, "ruby_ore: [");
		BlockKinds broken = read();
		assertTrue(broken.all().isEmpty());
		String message = assertThrows(IllegalStateException.class, () -> broken.put("moon", RUBY)).getMessage();
		assertTrue(message.startsWith("plugins/script.java/blocks.yml can't be read (line 1: "), message);
		assertTrue(message.endsWith("). It says which block in your worlds is which, so repair it, and restart the server."), message);
		assertEquals("ruby_ore: [", Files.readString(file));
	}

	@Test
	void whatDoesntMakeSenseInItIsLeftOut() throws IOException {
		Files.writeString(file, """
				a: {kinds: ['minecraft:stone', '%1$s'], pictures: {side: a.png}}
				b: {kinds: ['%1$s'], pictures: {side: b.png}}
				c: 5
				""".formatted(FIRST));
		BlockKinds read = read();
		assertEquals(List.of(FIRST), read.get("a").kinds());
		assertNull(read.get("b"));
		assertNull(read.get("c"));
	}
}
