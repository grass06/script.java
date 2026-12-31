package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import org.bukkit.Material;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The folder whose files players get in a resource pack. */
class PackFolderTest {
	private static final String OURS = "assets/script.java/";

	@TempDir
	Path home;
	private Path folder;
	private final List<String> logged = new ArrayList<>();
	private final List<BlockKinds.Known> blocks = new ArrayList<>();
	private PackFolder pack;

	@BeforeEach
	void setUp() throws IOException {
		folder = Files.createDirectory(home.resolve("pack"));
		pack = new PackFolder(folder, logged::add, () -> blocks, name -> name.getKey().startsWith("entity."));
	}

	/** @param visible how many columns aren't empty */
	private void picture(String name, int width, int height, int visible) throws IOException {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		for (int x = 0; x < visible; x++) image.setRGB(x, x % height, 0xffff0000);
		Files.createDirectories(folder.resolve(name).getParent());
		ImageIO.write(image, "png", folder.resolve(name).toFile());
	}

	private void picture(String name, int width, int height) throws IOException {
		picture(name, width, height, width);
	}

	private void write(String name, String text) throws IOException {
		Files.createDirectories(folder.resolve(name).getParent());
		Files.writeString(folder.resolve(name), text);
	}

	private Map<String, byte[]> files() throws IOException {
		Map<String, byte[]> files = new TreeMap<>();
		try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(pack.pack().zip()))) {
			for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) files.put(entry.getName(), zip.readAllBytes());
		}
		return files;
	}

	private JsonObject json(String path) throws IOException {
		byte[] content = files().get(path);
		assertTrue(content != null, () -> path + " isn't there");
		return JsonParser.parseString(new String(content, StandardCharsets.UTF_8)).getAsJsonObject();
	}

	private static String error(Runnable code) {
		return assertThrows(IllegalArgumentException.class, code::run).getMessage();
	}

	@Test
	void aPictureIsForItems() throws IOException {
		picture("Ruby Sword.png", 16, 16);
		assertTrue(pack.read());
		assertEquals(List.of("The resource pack for players is ready: 1 file, 3 KB."), logged);
		assertEquals("script.java:flat/ruby_sword", pack.model("Ruby Sword.png", Material.PAPER).toString());
		assertEquals("script.java:held/ruby_sword", pack.model("Ruby Sword.png", Material.IRON_SWORD).toString());
		assertEquals("script.java:held/ruby_sword", pack.model("Ruby Sword.png", Material.STICK).toString());
		assertEquals("{\"type\":\"minecraft:model\",\"model\":\"script.java:item/held/ruby_sword\"}",
				json(OURS + "items/held/ruby_sword.json").get("model").toString());
		assertEquals("{\"parent\":\"minecraft:item/handheld\",\"textures\":{\"layer0\":\"script.java:item/ruby_sword\"}}",
				json(OURS + "models/item/held/ruby_sword.json").toString());
		assertEquals("\"minecraft:item/generated\"", json(OURS + "models/item/flat/ruby_sword.json").get("parent").toString());
		assertArrayEquals(Files.readAllBytes(folder.resolve("Ruby Sword.png")), files().get(OURS + "textures/item/ruby_sword.png"));
		assertEquals("{\"description\":\"The pictures and sounds of this server\",\"pack_format\":46,\"supported_formats\":[46,64],\"min_format\":46,\"max_format\":9999}",
				json("pack.mcmeta").get("pack").toString());
		assertFalse(files().containsKey(OURS + "sounds.json"));
	}

	@Test
	void otherPicturesBecomePngs() throws IOException {
		ImageIO.write(new BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB), "jpg", folder.resolve("photo.jpg").toFile());
		pack.read();
		assertEquals("script.java:flat/photo", pack.model("photo.jpg", Material.PAPER).toString());
		assertEquals(20, ImageIO.read(new ByteArrayInputStream(files().get(OURS + "textures/item/photo.png"))).getWidth());
	}

	@Test
	void iconsAreInTheSizeOfText() throws IOException {
		picture("ranks/admin.png", 40, 16);
		picture("dot.png", 5, 5);
		pack.read();
		Component icon = Script.text("<red>" + pack.icon("ranks/admin.png", false) + " Steve");
		TextComponent letter = find(icon, "\uE000");
		assertEquals(Key.key("script.java:ranks/admin"), letter.font());
		assertEquals("\uE000 Steve", Script.plain(icon));
		assertEquals("[{\"type\":\"bitmap\",\"file\":\"script.java:item/ranks/admin.png\",\"height\":9,\"ascent\":8,\"chars\":[\"\uE000\"]},"
				+ "{\"type\":\"bitmap\",\"file\":\"script.java:item/ranks/admin.png\",\"height\":16,\"ascent\":11,\"chars\":[\"\uE001\"]},"
				+ "{\"type\":\"bitmap\",\"file\":\"script.java:item/ranks/admin.png\",\"height\":16,\"ascent\":13,\"chars\":[\"\uE002\"]},"
				+ "{\"type\":\"space\",\"advances\":{\"\uE003\":-8,\"\uE004\":-33}}]", json(OURS + "font/ranks/admin.json").get("providers").toString());
		assertEquals("[{\"type\":\"bitmap\",\"file\":\"script.java:item/dot.png\",\"height\":5,\"ascent\":5,\"chars\":[\"\uE000\"]},"
				+ "{\"type\":\"bitmap\",\"file\":\"script.java:item/dot.png\",\"height\":5,\"ascent\":5,\"chars\":[\"\uE001\"]}]",
				json(OURS + "font/dot.json").get("providers").toString());
		assertEquals("\uE001", Script.plain(Script.text(pack.icon("dot.png", true))));
	}

	/** The one with this text. */
	private static TextComponent find(Component text, String content) {
		if (text instanceof TextComponent here && here.content().equals(content)) return here;
		return text.children().stream().map(child -> find(child, content)).filter(found -> found != null).findFirst().orElse(null);
	}

	/** Otherwise the color of the text would be on top of it, and there'd be a second one behind it. */
	@Test
	void iconsKeepTheirColors() throws IOException {
		picture("coin.png", 9, 9);
		Component text = Script.text("<red>5 " + pack.icon("coin.png", false)).compact();
		TextComponent icon = find(text, "\uE000");
		assertEquals(NamedTextColor.WHITE, icon.color());
		assertEquals(ShadowColor.none(), icon.shadowColor());
	}

	@Test
	void aMenuHasAPictureBehindIt() throws IOException {
		picture("shop.png", 200, 168, 176);
		pack.read();
		assertEquals("\uE003\uE002\uE004", Script.plain(Script.text(pack.background("shop.png"))));
		// The picture starts at the corner, 8 to the left of the title, and the game adds 1 to its 176 columns.
		assertTrue(new String(files().get(OURS + "font/shop.json"), StandardCharsets.UTF_8).endsWith("{\"\\ue003\": -8, \"\\ue004\": -169}}]}"));
		picture("small.png", 12, 12);
		assertEquals("small.png is 12 x 12 pixels, and that's too small for behind a menu. A menu is 176 pixels wide.",
				error(() -> pack.background("small.png")));
	}

	@Test
	void bigPicturesDontFitInAText() throws IOException {
		picture("wall.png", 300, 200);
		pack.read();
		assertFalse(files().containsKey(OURS + "font/wall.json"));
		assertEquals("wall.png is 300 x 200 pixels, and that's too big. It can be 256 x 256 at most.", error(() -> pack.icon("wall.png", true)));
		assertEquals("script.java:flat/wall", pack.model("wall.png", Material.PAPER).toString());
	}

	@Test
	void armorIsPaintedInOneShape() throws IOException {
		picture("suit.png", 64, 32);
		picture("ruby.png", 16, 16);
		pack.read();
		assertEquals("script.java:suit", pack.armor("suit.png").toString());
		assertEquals("[{\"texture\":\"script.java:suit\"}]", json(OURS + "equipment/suit.json").getAsJsonObject("layers").get("humanoid_leggings").toString());
		for (String layer : List.of("humanoid", "humanoid_leggings", "wings")) {
			assertTrue(files().containsKey(OURS + "textures/entity/equipment/" + layer + "/suit.png"), layer);
		}
		assertFalse(files().containsKey(OURS + "equipment/ruby.json"));
		assertEquals("ruby.png is 16 x 16 pixels. What players wear needs a picture of 64 x 32 pixels, or 128 x 64 and so on, painted like"
				+ " Minecraft's own armor.", error(() -> pack.armor("ruby.png")));
	}

	@Test
	void soundsHaveNames() throws IOException {
		write("Boom.ogg", "OggS ...");
		write("music/long.ogg", "OggS" + "x".repeat(400_000));
		pack.read();
		assertEquals("script.java:boom", pack.sound("Boom.ogg").toString());
		JsonObject sounds = json(OURS + "sounds.json");
		assertEquals("{\"sounds\":[{\"name\":\"script.java:boom\",\"stream\":false}]}", sounds.get("boom").toString());
		assertEquals("{\"sounds\":[{\"name\":\"script.java:music/long\",\"stream\":true}]}", sounds.get("music/long").toString());
		assertEquals("OggS ...", new String(files().get(OURS + "sounds/boom.ogg"), StandardCharsets.UTF_8));
		assertEquals("Boom.ogg isn't a picture.", error(() -> pack.icon("Boom.ogg", false)));
	}

	@Test
	void modelsFindTheirPictures() throws IOException {
		picture("swords/Big Sword.png", 32, 32);
		picture("handle.png", 16, 16);
		write("swords/big.json", """
				{"textures": {"0": "Big Sword", "1": "custom/handle", "2": "minecraft:block/stone", "particle": "#0"}, "elements": []}""");
		pack.read();
		assertEquals("script.java:model/swords/big", pack.model("swords/big.json", Material.PAPER).toString());
		assertEquals("{\"0\":\"script.java:item/swords/big_sword\",\"1\":\"script.java:item/handle\",\"2\":\"minecraft:block/stone\",\"particle\":\"#0\"}",
				json(OURS + "models/item/model/swords/big.json").get("textures").toString());
		assertEquals("\"script.java:item/model/swords/big\"", json(OURS + "items/model/swords/big.json").getAsJsonObject("model").get("model").toString());
	}

	@Test
	void picturesBelowEachOtherMove() throws IOException {
		picture("fire.png", 16, 64);
		picture("slow.png", 16, 32);
		write("slow.png.mcmeta", "{\"animation\": {\"frametime\": 20}}");
		picture("still.png", 16, 20);
		pack.read();
		assertEquals("{\"animation\":{\"frametime\":2}}", json(OURS + "textures/item/fire.png.mcmeta").toString());
		assertEquals("{\"animation\":{\"frametime\":20}}", json(OURS + "textures/item/slow.png.mcmeta").toString());
		assertFalse(files().containsKey(OURS + "textures/item/still.png.mcmeta"));
		assertEquals(List.of("The resource pack for players is ready: 3 files, 6 KB."), logged);
	}

	@Test
	void aWholePackCanBeInThere() throws IOException {
		write("assets/minecraft/lang/en_us.json", "{\"block.minecraft.dirt\": \"Mud\"}");
		write("new/assets/minecraft/texts/end.txt", "The end");
		write("other/readme.json", "{\"elements\": []}");
		write("pack.mcmeta", """
				{"pack": {"description": "Mine", "pack_format": 80}, "overlays": {"entries": [{"directory": "new", "formats": 90}]}}""");
		pack.read();
		assertEquals("{\"block.minecraft.dirt\":\"Mud\"}", json("assets/minecraft/lang/en_us.json").toString());
		assertTrue(files().containsKey("new/assets/minecraft/texts/end.txt"));
		assertFalse(files().containsKey("other/readme.json"));
		assertTrue(files().containsKey(OURS + "items/model/other/readme.json"));
		assertEquals("\"Mine\"", json("pack.mcmeta").getAsJsonObject("pack").get("description").toString());
	}

	private static final String KIND = "down=true,east=false,north=false,south=false,up=false,west=";

	private void block(String name, BlockKinds.Look look, String... kinds) {
		blocks.add(new BlockKinds.Known(name, List.of(kinds), look));
	}

	private JsonObject variants(String block) throws IOException {
		return json("assets/minecraft/blockstates/" + block + ".json").getAsJsonObject("variants");
	}

	@Test
	void ownBlocksHaveTheirOwnLook() throws IOException {
		picture("Ruby Ore.png", 16, 16);
		block("ruby_ore", new BlockKinds.Look("Ruby Ore.png", null, null, null), "minecraft:red_mushroom_block[" + KIND + "false]");
		block("moon", new BlockKinds.Look("Ruby Ore.png", null, null, null), "minecraft:red_mushroom_block[" + KIND + "true]", "minecraft:mushroom_stem[" + KIND + "true]");
		assertTrue(pack.read());
		assertEquals("The resource pack for players is ready: 1 file, 2 blocks, 4 KB.", logged.getLast());
		assertEquals("{\"" + KIND + "false\":{\"model\":\"script.java:block/ruby_ore\"},\"" + KIND + "true\":{\"model\":\"script.java:block/moon\"}}",
				variants("red_mushroom_block").toString());
		assertEquals("{\"" + KIND + "true\":{\"model\":\"script.java:block/moon\"}}", variants("mushroom_stem").toString());
		assertFalse(files().containsKey("assets/minecraft/blockstates/brown_mushroom_block.json"));
		assertEquals("{\"parent\":\"minecraft:block/cube_all\",\"textures\":{\"all\":\"script.java:block/ruby_ore\"}}",
				json(OURS + "models/block/ruby_ore.json").toString());
		// Blocks and items don't share their pictures.
		assertArrayEquals(Files.readAllBytes(folder.resolve("Ruby Ore.png")), files().get(OURS + "textures/block/ruby_ore.png"));
		assertEquals("\"script.java:block/ruby_ore\"", json(OURS + "items/block/ruby_ore.json").getAsJsonObject("model").get("model").toString());
	}

	@Test
	void ownBlocksHaveSides() throws IOException {
		for (String name : List.of("side", "top", "bottom", "front")) picture(name + ".png", 16, 16);
		block("crate", new BlockKinds.Look("side.png", "top.png", null, null), "minecraft:red_mushroom_block[" + KIND + "false]");
		block("grass", new BlockKinds.Look("side.png", "top.png", "bottom.png", null), "minecraft:red_mushroom_block[" + KIND + "true]");
		block("sand", new BlockKinds.Look("side.png", null, "bottom.png", null), "minecraft:brown_mushroom_block[" + KIND + "true]");
		block("oven", new BlockKinds.Look("side.png", "top.png", null, "front.png"), "minecraft:mushroom_stem[a]", "minecraft:mushroom_stem[b]",
				"minecraft:mushroom_stem[c]", "minecraft:mushroom_stem[d]");
		pack.read();
		assertEquals("{\"parent\":\"minecraft:block/cube_bottom_top\",\"textures\":{\"side\":\"script.java:block/side\",\"top\":\"script.java:block/top\","
				+ "\"bottom\":\"script.java:block/top\"}}", json(OURS + "models/block/crate.json").toString());
		assertEquals("\"script.java:block/bottom\"", json(OURS + "models/block/grass.json").getAsJsonObject("textures").get("bottom").toString());
		assertEquals("\"script.java:block/side\"", json(OURS + "models/block/sand.json").getAsJsonObject("textures").get("top").toString());
		assertEquals("{\"parent\":\"minecraft:block/orientable_with_bottom\",\"textures\":{\"side\":\"script.java:block/side\",\"top\":\"script.java:block/top\","
				+ "\"bottom\":\"script.java:block/top\",\"front\":\"script.java:block/front\"}}", json(OURS + "models/block/oven.json").toString());
		assertEquals("{\"a\":{\"model\":\"script.java:block/oven\"},\"b\":{\"model\":\"script.java:block/oven\",\"y\":90},"
				+ "\"c\":{\"model\":\"script.java:block/oven\",\"y\":180},\"d\":{\"model\":\"script.java:block/oven\",\"y\":270}}", variants("mushroom_stem").toString());
	}

	/** Like the grass of Minecraft. */
	@Test
	void ownBlocksCanBeTurned() throws IOException {
		picture("moon.png", 16, 16);
		block("moon", new BlockKinds.Look("moon.png", null, null, null, true), "minecraft:mushroom_stem[a]");
		pack.read();
		assertEquals("{\"a\":[{\"model\":\"script.java:block/moon\"},{\"model\":\"script.java:block/moon\",\"y\":90},"
				+ "{\"model\":\"script.java:block/moon\",\"y\":180},{\"model\":\"script.java:block/moon\",\"y\":270}]}", variants("mushroom_stem").toString());
		assertEquals("\"minecraft:block/cube_all\"", json(OURS + "models/block/moon.json").get("parent").toString());
	}

	@Test
	void ownBlocksCanBeModels() throws IOException {
		picture("wood/oak.png", 16, 16);
		write("wood/chair.json", """
				{"textures": {"0": "oak", "particle": "oak"}, "elements": [{"from": [0, 0, 0], "to": [16, 8, 16]}]}""");
		write("wood/table.json", "{\"parent\": \"minecraft:block/slab\", \"textures\": {\"side\": \"block/oak_planks\"}}");
		block("chair", new BlockKinds.Look("wood/chair.json", null, null, null));
		block("table", new BlockKinds.Look("wood/table.json", null, null, null), "minecraft:mushroom_stem[a]");
		assertTrue(pack.read());
		assertEquals("The resource pack for players is ready: 3 files, 2 blocks, 5 KB.", logged.getLast());
		assertEquals("{\"textures\":{\"0\":\"script.java:item/wood/oak\",\"particle\":\"script.java:item/wood/oak\"},"
				+ "\"elements\":[{\"from\":[0,0,0],\"to\":[16,8,16]}],\"parent\":\"minecraft:block/block\"}", json(OURS + "models/block/chair.json").toString());
		assertEquals("\"script.java:block/chair\"", json(OURS + "items/block/chair.json").getAsJsonObject("model").get("model").toString());
		assertEquals("\"minecraft:block/slab\"", json(OURS + "models/block/table.json").get("parent").toString());
		// It was one with pictures before, and there are still some in the world.
		assertEquals("{\"a\":{\"model\":\"script.java:block/table\"}}", variants("mushroom_stem").toString());
		assertFalse(files().containsKey("assets/minecraft/blockstates/red_mushroom_block.json"));

		write("wood/chair.json", "[]");
		pack.read();
		assertTrue(logged.contains("Players can't see the block chair: wood/chair.json isn't a model. Put the project of Blockbench itself in the folder, as a .bbmodel file."), logged.toString());
	}

	private void project(String name, FakeProject project) throws IOException {
		Files.createDirectories(folder.resolve(name).getParent());
		Files.write(folder.resolve(name), project.bytes());
	}

	@Test
	void projectsOfBlockbenchHaveBones() throws IOException {
		project("mobs/Robot.bbmodel", FakeProject.robot());
		// Its pictures have their own place, so one with the same name is fine.
		picture("mobs/robot.png", 16, 16);
		assertTrue(pack.read());
		assertTrue(logged.getLast().startsWith("The resource pack for players is ready: 2 files, "), logged.toString());
		assertArrayEquals(FakeProject.png(16, 16), files().get(OURS + "textures/item/mobs/robot.bbmodel/0.png"));
		assertEquals("{\"type\":\"minecraft:model\",\"model\":\"script.java:item/bone/mobs/robot/2\","
				+ "\"tints\":[{\"type\":\"minecraft:custom_model_data\",\"index\":0,\"default\":-1}]}", json(OURS + "items/bone/mobs/robot/2.json").get("model").toString());
		JsonObject head = json(OURS + "models/item/bone/mobs/robot/2.json");
		assertEquals("{\"0\":\"script.java:item/mobs/robot.bbmodel/0\",\"particle\":\"script.java:item/mobs/robot.bbmodel/0\"}", head.get("textures").toString());
		JsonObject face = head.getAsJsonArray("elements").get(0).getAsJsonObject();
		assertEquals("[4.0,8.0,4.0] [12.0,16.0,12.0]", face.get("from") + " " + face.get("to"));

		Blueprint robot = pack.blueprint("mobs/Robot.bbmodel");
		assertEquals("mobs/Robot.bbmodel", robot.file());
		assertEquals("script.java:bone/mobs/robot/2", robot.bones().get(2).look().toString());
		assertEquals(List.of(), robot.bones().get(2).cubes(), "only the pack needs them");
		assertEquals(robot, pack.known("mobs/Robot.bbmodel"));
		assertEquals(robot, pack.blueprint("mobs\\Robot.bbmodel"));
	}

	@Test
	void theirAnimationsPlaySoundsOfTheFolderAndOfTheGame() throws IOException {
		write("Boom.ogg", "OggS ...");
		write("mobs/roar.ogg", "OggS ...");
		project("mobs/robot.bbmodel", FakeProject.robot().animation("roar", "once", 3, FakeProject.sounds(
				"0 Boom", "0 mobs/roar.ogg", "0 D:\\\\sounds\\\\Boom.ogg", "0 entity.zombie.step", "0 minecraft:entity.zombie.step", "0 mypack:mobs/roar", "0 stomp", "0 stomp.ogg", "0 C:/a.ogg")));
		pack.read();
		assertEquals("[script.java:boom, script.java:mobs/roar, script.java:boom, minecraft:entity.zombie.step, minecraft:entity.zombie.step, mypack:mobs/roar]",
				pack.known("mobs/robot.bbmodel").movement("roar").sounds().stream().map(Blueprint.Moment::sound).toList().toString());
		assertEquals(List.of("C:/a.ogg", "stomp", "stomp.ogg"), pack.problems().stream().map(problem -> problem.split("\"")[1]).toList());
	}

	@Test
	void projectsOfBlockbenchAreItemsToo() throws IOException {
		project("robot.bbmodel", FakeProject.robot());
		project("lamp.bbmodel", new FakeProject("java_block").picture(16, 16).cube("a", "4, 0, 4", "12, 10, 12").tree("a"));
		FakeProject big = new FakeProject("java_block").picture(16, 16).cube("a", "0, 0, 0", "16, 56, 16").tree("a");
		big.json.add("display", JsonParser.parseString("{\"gui\": {\"scale\": [0.5, 0.5, 0.5]}}"));
		project("big.bbmodel", big);
		pack.read();
		assertEquals("script.java:whole/robot", pack.model("robot.bbmodel", Material.PAPER).toString());
		assertEquals("{\"type\":\"minecraft:model\",\"model\":\"script.java:item/whole/robot\"}", json(OURS + "items/whole/robot.json").get("model").toString());
		// 32 pixels high, so it's half as big in a slot.
		JsonObject robot = json(OURS + "models/item/whole/robot.json");
		assertEquals("\"minecraft:block/block\"", robot.get("parent").toString());
		assertEquals("[6.0,0.0,7.0] [10.0,6.0,9.0]", corners(robot));
		// This one is for the size of a block already.
		assertEquals("[4.0,0.0,4.0] [12.0,10.0,12.0]", corners(json(OURS + "models/item/whole/lamp.json")));
		JsonObject tower = json(OURS + "models/item/whole/big.json");
		assertEquals("[4.0,4.0,4.0] [12.0,32.0,12.0]", corners(tower));
		assertEquals("{\"gui\":{\"scale\":[0.5,0.5,0.5]}}", tower.get("display").toString());
		assertFalse(tower.has("parent"));
	}

	/** Of the first cube. */
	private static String corners(JsonObject model) {
		JsonObject cube = model.getAsJsonArray("elements").get(0).getAsJsonObject();
		return cube.get("from") + " " + cube.get("to");
	}

	@Test
	void ownBlocksCanBeProjectsOfBlockbench() throws IOException {
		project("chair.bbmodel", new FakeProject("free").picture(16, 16).cube("a", "-4, 0, -4", "4, 10, 4").tree("a"));
		project("tower.bbmodel", new FakeProject("free").picture(16, 16).cube("a", "-4, 0, -4", "4, 40, 4").tree("a"));
		block("chair", new BlockKinds.Look("chair.bbmodel", null, null, null));
		block("tower", new BlockKinds.Look("tower.bbmodel", null, null, null));
		pack.read();
		JsonObject chair = json(OURS + "models/block/chair.json");
		assertEquals("[4.0,0.0,4.0] [12.0,10.0,12.0]", corners(chair));
		assertEquals("\"minecraft:block/block\"", chair.get("parent").toString());
		assertEquals("\"script.java:item/chair.bbmodel/0\"", chair.getAsJsonObject("textures").get("0").toString());
		assertEquals(List.of("Players can't see the block tower: tower.bbmodel is too big for a block. It can be 3 blocks wide, and 2 blocks high."
				+ " Without a block it can have any size: model(place, \"tower.bbmodel\")"), pack.problems());
	}

	@Test
	void everythingCanStandInTheWorld() throws IOException {
		picture("coin.png", 16, 16);
		write("chair.json", "{\"elements\": []}");
		pack.read();
		assertEquals("script.java:flat/coin", pack.blueprint("coin.png").bones().getFirst().look().toString());
		assertEquals("script.java:model/chair", pack.blueprint("chair.json").bones().getFirst().look().toString());
		assertEquals("mypack:robot", pack.blueprint("mypack:robot").bones().getFirst().look().toString());
		assertNull(pack.known("coin.png"));
		assertEquals("coin.png has no animation \"walk\". It has none at all.", error(() -> pack.blueprint("coin.png").movement("walk")));
		// A script can be faster than the pack.
		project("robot.bbmodel", FakeProject.robot());
		assertNull(pack.known("robot.bbmodel"));
		Blueprint robot = pack.blueprint("robot.bbmodel");
		pack.read();
		assertEquals(robot.version(), pack.known("robot.bbmodel").version());
	}

	@Test
	void projectsOfBlockbenchSayWhatIsMissing() throws IOException {
		project("mesh.bbmodel", FakeProject.robot().element("name: tail, uuid: tail, type: mesh"));
		FakeProject alone = new FakeProject("free").picture(16, 16).cube("a", "0, 0, 0", "2, 2, 2").tree("a");
		alone.json.getAsJsonArray("textures").get(0).getAsJsonObject().remove("source");
		project("mobs/alone.bbmodel", alone);
		pack.read();
		assertEquals(List.of("mesh.bbmodel has something that's no cube (tail). The game can only show cubes, so it isn't there.",
				"mobs/alone.bbmodel needs the picture skin.png, and that isn't there. Put it into the same folder."), pack.problems());
		assertEquals("mobs/alone.bbmodel needs the picture skin.png, and that isn't there. Put it into the same folder.", error(() -> pack.blueprint("mobs/alone.bbmodel")));
		picture("mobs/skin.png", 16, 16);
		pack.read();
		assertEquals("script.java:bone/mobs/alone/0", pack.blueprint("mobs/alone.bbmodel").bones().getFirst().look().toString());
		assertTrue(files().containsKey(OURS + "textures/item/mobs/alone.bbmodel/0.png"));
	}

	/** Then there doesn't have to be a file. */
	@Test
	void ownBlocksCanLookLikeOnesOfTheGame() throws IOException {
		block("old_stone", new BlockKinds.Look("minecraft:stone", "minecraft:block/oak_log_top", null, null), "minecraft:red_mushroom_block[a]");
		assertTrue(pack.read());
		assertEquals("The resource pack for players is ready: 1 block, 2 KB.", logged.getLast());
		assertEquals("{\"side\":\"minecraft:block/stone\",\"top\":\"minecraft:block/oak_log_top\",\"bottom\":\"minecraft:block/oak_log_top\"}",
				json(OURS + "models/block/old_stone.json").get("textures").toString());
	}

	/** Or all blocks of the game would look rough from far away. */
	@Test
	void picturesOnBlocksHaveAGoodSize() throws IOException {
		picture("small.png", 5, 5);
		picture("odd.png", 20, 20);
		picture("film.png", 20, 60);
		picture("wide.png", 1000, 600);
		picture("good.png", 32, 64);
		write("film.png.mcmeta", "{\"animation\": {\"frametime\": 20}}");
		for (String name : List.of("small", "odd", "film", "wide", "good")) block(name, new BlockKinds.Look(name + ".png", null, null, null), "minecraft:mushroom_stem[" + name + "]");
		pack.read();
		assertEquals("16 x 16", blockPicture("small"));
		assertEquals("32 x 32", blockPicture("odd"));
		assertEquals("32 x 96", blockPicture("film"));
		assertEquals("512 x 512", blockPicture("wide"));
		assertEquals("32 x 64", blockPicture("good"));
		assertEquals("{\"animation\":{\"frametime\":20}}", json(OURS + "textures/block/film.png.mcmeta").toString());
		assertEquals("{\"animation\":{\"frametime\":2}}", json(OURS + "textures/block/good.png.mcmeta").toString());
		assertFalse(files().containsKey(OURS + "textures/block/odd.png.mcmeta"));
		BufferedImage odd = ImageIO.read(new ByteArrayInputStream(files().get(OURS + "textures/block/odd.png")));
		assertEquals(0xffff0000, odd.getRGB(0, 0));
		assertEquals(0, odd.getRGB(31, 0));
	}

	private String blockPicture(String name) throws IOException {
		BufferedImage image = ImageIO.read(new ByteArrayInputStream(files().get(OURS + "textures/block/" + name + ".png")));
		return image.getWidth() + " x " + image.getHeight();
	}

	@Test
	void aBlockWithoutItsPictureIsLeftOut() throws IOException {
		picture("ruby.png", 16, 16);
		write("tada.ogg", "OggS ...");
		block("moon", new BlockKinds.Look("moon.png", null, null, null), "minecraft:red_mushroom_block[a]");
		block("song", new BlockKinds.Look("tada.ogg", null, null, null), "minecraft:red_mushroom_block[b]");
		block("ruby", new BlockKinds.Look("ruby.png", null, null, null), "minecraft:red_mushroom_block[c]");
		pack.read();
		assertEquals(List.of("Players can't see the block moon: There's no \"moon.png\" in the folder plugins/script.java/pack. It has ruby.png, tada.ogg.",
				"Players can't see the block song: tada.ogg isn't a picture.", "The resource pack for players is ready: 2 files, 1 block, 4 KB."), logged);
		assertEquals("[c]", variants("red_mushroom_block").keySet().toString());
	}

	/** Someone's own pack can change mushroom blocks too, and what it says about several kinds at once can't be there next to ours. */
	@Test
	void ownBlocksGoIntoAWholePack() throws IOException {
		picture("ruby.png", 16, 16);
		block("ruby", new BlockKinds.Look("ruby.png", null, null, null), "minecraft:red_mushroom_block[" + KIND + "false]");
		block("moon", new BlockKinds.Look("ruby.png", null, null, null), "minecraft:brown_mushroom_block[" + KIND + "false]");
		write("assets/minecraft/blockstates/red_mushroom_block.json", """
				{"variants": {"up=false": {"model": "a"}, "west=true,up=true": {"model": "b"},
				"west=false,up=true,south=true,north=true,east=true,down=true": {"model": "c"}}}""");
		write("assets/minecraft/blockstates/brown_mushroom_block.json", "{\"multipart\": [{\"apply\": {\"model\": \"d\"}}]}");
		pack.read();
		JsonObject red = variants("red_mushroom_block");
		assertEquals(32 + 16 + 1, red.size());
		assertEquals("{\"model\":\"script.java:block/ruby\"}", red.get(KIND + "false").toString());
		assertEquals("{\"model\":\"a\"}", red.get(KIND + "true").toString());
		assertEquals("{\"model\":\"b\"}", red.get("down=false,east=false,north=false,south=false,up=true,west=true").toString());
		assertEquals("{\"model\":\"c\"}", red.get("down=true,east=true,north=true,south=true,up=true,west=false").toString());
		JsonObject brown = json("assets/minecraft/blockstates/brown_mushroom_block.json");
		assertEquals("[{\"apply\":{\"model\":\"d\"}}]", brown.get("multipart").toString());
		assertEquals(1, brown.getAsJsonObject("variants").size());
	}

	@Test
	void whatDoesntWorkIsLeftOut() throws IOException {
		picture("coin.png", 9, 9);
		write("broken.png", "not a picture");
		write("boom.mp3", "ID3");
		write("fake.ogg", "ID3");
		write("sword.bbmodel", "{}");
		write("list.json", "[1, 2]");
		write("other.json", "{\"a\": 1}");
		write("readme.txt", "Hello");
		write(".hidden/ruby.png", "nothing");
		write("Coin.jpg", "nothing");
		ImageIO.write(new BufferedImage(9, 9, BufferedImage.TYPE_INT_RGB), "gif", folder.resolve("coin.gif").toFile());
		pack.read();
		assertEquals(List.of("Coin.jpg isn't a picture that Java can read. Save it as a PNG file.",
				"boom.mp3 isn't an OGG file, and Minecraft only plays those.",
				"broken.png isn't a picture that Java can read. Save it as a PNG file.",
				"coin.png has the same name as another file for Minecraft, so it isn't there. Give it another name.",
				"fake.ogg isn't a real OGG file.",
				"list.json isn't a model. Put the project of Blockbench itself in the folder, as a .bbmodel file.",
				"other.json isn't a model for items and blocks. Put the project of Blockbench itself in the folder, as a .bbmodel file.",
				"sword.bbmodel isn't a project of Blockbench, or it's broken.",
				"The resource pack for players is ready: 1 file, 2 KB."), logged);
		assertEquals("boom.mp3 isn't an OGG file, and Minecraft only plays those.", error(() -> pack.sound("boom.mp3")));
		assertEquals("readme.txt isn't something that Minecraft can use. It takes pictures (PNG), sounds (OGG) and 3D models from Blockbench (BBMODEL or JSON).",
				error(() -> pack.icon("readme.txt", false)));
	}

	@Test
	void missingFilesAreExplained() throws IOException {
		assertEquals("There's no \"ruby.png\" in the folder plugins/script.java/pack. It has no files yet.", error(() -> pack.model("ruby.png", Material.PAPER)));
		picture("coin.png", 9, 9);
		picture("a/logo.png", 9, 9);
		pack.read();
		assertEquals("There's no \"ruby.png\" in the folder plugins/script.java/pack. It has a/logo.png, coin.png.",
				error(() -> pack.model("ruby.png", Material.PAPER)));
		Files.createDirectory(home.resolve("pictures"));
		Files.writeString(home.resolve("pictures/ruby.png"), "");
		assertEquals("There's no \"ruby.png\" in the folder plugins/script.java/pack. It's in the folder pictures, but that one is for maps.",
				error(() -> pack.model("ruby.png", Material.PAPER)));
	}

	@Test
	void itNoticesChanges() throws IOException, InterruptedException {
		assertFalse(pack.read());
		assertNull(pack.pack());
		assertEquals(List.of(), logged);
		picture("coin.png", 9, 9);
		// A script can be faster than the pack.
		assertEquals("script.java:flat/coin", pack.model("coin.png", Material.PAPER).toString());
		assertFalse(look(), "someone can still be copying it");
		assertTrue(look());
		PackFolder.Pack first = pack.pack();
		assertEquals(40, first.hash().length());
		assertFalse(look());
		assertFalse(pack.read());
		assertEquals(first, pack.pack());

		PackFolder same = new PackFolder(folder, logged::add);
		same.read();
		assertEquals(first.hash(), same.pack().hash(), "the same files make the same pack");

		picture("coin.png", 10, 10);
		look();
		assertTrue(look());
		assertNotEquals(first.hash(), pack.pack().hash());
		Files.delete(folder.resolve("coin.png"));
		look();
		assertTrue(look());
		assertNull(pack.pack());
		assertEquals("There's no resource pack for players any more.", logged.getLast());
	}

	private boolean look() throws InterruptedException {
		// It waits a while between two looks.
		Thread.sleep(200);
		return pack.lookForChanges();
	}
}
