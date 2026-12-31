package dev.scriptjava;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.scriptjava.BlockKinds.Known;
import dev.scriptjava.BlockKinds.Look;
import dev.scriptjava.Blockbench.Project;
import dev.scriptjava.Blueprint.Bone;
import dev.scriptjava.Blueprint.Cube;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.bukkit.NamespacedKey;
import org.joml.Vector3f;

/**
 * Makes the resource pack. Each file gets the small JSON files around it that Minecraft wants, for everything a script can do
 * with it. So the pack only depends on what's in the folder and on the own blocks, and not on everything else in the scripts.
 */
final class PackWriter {
	/** Bigger pictures can't be in a text. */
	static final int LARGEST_ICON = 256;
	/** What fits in a line. */
	private static final int TEXT_HEIGHT = 9;

	/** Letters that no language has. The first three are the same picture. */
	static final char ICON = '\uE000';
	static final char BIG_ICON = '\uE001';
	static final char BACKGROUND = '\uE002';
	/** They only move what comes after them: to the corner of a menu, and back to where its title goes. */
	static final char TO_CORNER = '\uE003';
	static final char TO_TITLE = '\uE004';

	/** Where the title of a menu is. */
	private static final int TITLE_X = 8;
	private static final int TITLE_ASCENT = 13;

	/** The game reads long sounds while it plays them, and keeps short ones in memory. */
	private static final int LONG_SOUND = 300_000;
	/** All files are from the same day, so that the same files are always the same pack. */
	private static final LocalDateTime DAY = LocalDateTime.of(1980, 1, 1, 0, 0);

	/** Of a mushroom block, in the order of Minecraft. */
	private static final List<String> SIDES = List.of("down", "east", "north", "south", "up", "west");

	private static final String ASSETS = "assets/" + Marks.NAMESPACE + "/";
	private static final String ABOUT = """
			{"pack": {"description": "The pictures and sounds of this server",
			"pack_format": 46, "supported_formats": [46, 64], "min_format": 46, "max_format": 9999}}
			""";

	private final Map<String, byte[]> files = new TreeMap<>();
	private final Map<String, String> sounds = new TreeMap<>();
	/** What the kinds of mushroom blocks look like that are own blocks, by the name of the block. */
	private final Map<String, JsonObject> kinds = new TreeMap<>();

	PackWriter() {
		put("pack.mcmeta", ABOUT);
	}

	/** A file of a resource pack that someone made with something else. */
	void put(String path, byte[] content) {
		files.put(path, content);
	}

	private void put(String path, String text) {
		put(path, text.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * @param pictures finds the other pictures for a model
	 * @throws IllegalArgumentException when something is wrong with it
	 */
	void add(PackFile file, Function<String, PackFile> pictures) {
		switch (file.kind()) {
			case PICTURE -> addPicture(file);
			case MODEL -> addModel(file, pictures);
			case PROJECT -> addProject(file, Blockbench.read(file, pictures));
			case SOUND -> {
				put(ASSETS + "sounds/" + file.key() + ".ogg", file.content());
				sounds.put(file.key(), """
						{"sounds": [{"name": "%s:%s", "stream": %s}]}""".formatted(Marks.NAMESPACE, file.key(), file.content().length > LONG_SOUND));
			}
		}
	}

	private void addPicture(PackFile picture) {
		String key = picture.key();
		put(ASSETS + "textures/item/" + key + ".png", picture.content());
		if (picture.isFilm()) put(ASSETS + "textures/item/" + key + ".png.mcmeta", "{\"animation\": {\"frametime\": 2}}");
		addItem("flat/" + key, flatModel("generated", key));
		addItem("held/" + key, flatModel("handheld", key));
		if (picture.fitsInText()) put(ASSETS + "font/" + key + ".json", font(picture));
		if (picture.isArmor()) {
			String layer = "[{\"texture\": \"" + Marks.NAMESPACE + ":" + key + "\"}]";
			put(ASSETS + "equipment/" + key + ".json", """
					{"layers": {"humanoid": %1$s, "humanoid_leggings": %1$s, "wings": %1$s}}""".formatted(layer));
			for (String part : new String[] {"humanoid", "humanoid_leggings", "wings"}) {
				put(ASSETS + "textures/entity/equipment/" + part + "/" + key + ".png", picture.content());
			}
		}
	}

	/** Instead of the usual one, when someone wants it faster or in another order. */
	void animate(PackFile picture, byte[] description) {
		put(ASSETS + "textures/item/" + picture.key() + ".png.mcmeta", description);
	}

	private static String flatModel(String parent, String key) {
		return """
				{"parent": "minecraft:item/%s", "textures": {"layer0": "%s:item/%s"}}""".formatted(parent, Marks.NAMESPACE, key);
	}

	private void addItem(String name, String model) {
		put(ASSETS + "models/item/" + name + ".json", model);
		put(ASSETS + "items/" + name + ".json", itemModel("item/" + name));
	}

	private static String itemModel(String model) {
		return """
				{"model": {"type": "minecraft:model", "model": "%s:%s"}}""".formatted(Marks.NAMESPACE, model);
	}

	private static String font(PackFile picture) {
		int height = picture.height();
		StringBuilder font = new StringBuilder("{\"providers\": [");
		font.append(letter(picture, ICON, Math.min(height, TEXT_HEIGHT), middle(Math.min(height, TEXT_HEIGHT)))).append(", ");
		font.append(letter(picture, BIG_ICON, height, middle(height)));
		if (height >= TITLE_ASCENT) {
			font.append(", ").append(letter(picture, BACKGROUND, height, TITLE_ASCENT));
			font.append(String.format(Locale.ROOT, ", {\"type\": \"space\", \"advances\": {\"\\u%04x\": %d, \"\\u%04x\": %d}}",
					(int) TO_CORNER, -TITLE_X, (int) TO_TITLE, TITLE_X - visibleWidth(picture) - 1));
		}
		return font.append("]}").toString();
	}

	private static String letter(PackFile picture, char letter, int height, int ascent) {
		return String.format(Locale.ROOT, "{\"type\": \"bitmap\", \"file\": \"%s:item/%s.png\", \"height\": %d, \"ascent\": %d, \"chars\": [\"\\u%04x\"]}",
				Marks.NAMESPACE, picture.key(), height, ascent, (int) letter);
	}

	/** How far up it has to go to be in the middle of the line. A capital letter is 7 pixels high. */
	private static int middle(int height) {
		return Math.min(height, (height + 7) / 2);
	}

	/** Like the game counts it: empty columns on the right don't take any room. */
	private static int visibleWidth(PackFile picture) {
		BufferedImage image = picture.image();
		for (int x = image.getWidth() - 1; x >= 0; x--) {
			for (int y = 0; y < image.getHeight(); y++) if (image.getRGB(x, y) >>> 24 != 0) return x + 1;
		}
		return 0;
	}

	private void addModel(PackFile file, Function<String, PackFile> pictures) {
		addItem("model/" + file.key(), model(file, pictures).toString());
	}

	/** Its pictures, each bone alone for what's in the world, and everything in one piece for items. */
	void addProject(PackFile file, Project project) {
		project.textures().forEach((number, texture) -> {
			String path = ASSETS + "textures/" + paintings(file) + number + ".png";
			put(path, texture.png());
			if (texture.animation() != null) put(path + ".mcmeta", texture.animation());
		});
		String pictures = Marks.NAMESPACE + ":" + paintings(file);
		for (Bone bone : project.blueprint().bones()) {
			if (bone.look() == null) continue;
			String name = bone.look().getKey();
			put(ASSETS + "models/item/" + name + ".json", CubeModel.write(CubeModel.placed(bone.cubes(), 1 / bone.scale(), new Vector3f()), pictures, true).toString());
			// It gets red when someone hits it.
			put(ASSETS + "items/" + name + ".json", """
					{"model": {"type": "minecraft:model", "model": "%s:item/%s", "tints": [{"type": "minecraft:custom_model_data", "index": 0, "default": -1}]}}"""
					.formatted(Marks.NAMESPACE, name));
		}
		addItem("whole/" + file.key(), inHands(CubeModel.write(forItems(project), pictures, false), project).toString());
	}

	/** Where the pictures of a project are. One next to it can have the same name. */
	private static String paintings(PackFile project) {
		return "item/" + project.key() + ".bbmodel/";
	}

	/** In the size that it was made for, or so that it fits into a slot. */
	private static List<Cube> forItems(Project project) {
		List<Cube> cubes = asBlock(project);
		if (project.isBlock()) return CubeModel.placed(cubes, 1 / CubeModel.scale(cubes), new Vector3f());
		Vector3f[] around = CubeModel.around(cubes);
		Vector3f size = new Vector3f(around[1]).sub(around[0]);
		float fitting = Blueprint.BLOCK / Math.max(size.x, Math.max(size.y, size.z));
		return CubeModel.placed(cubes, fitting, new Vector3f(around[0]).add(around[1]).mul(-fitting / 2));
	}

	/** In its real size, standing on the ground of a block. */
	private static List<Cube> asBlock(Project project) {
		return CubeModel.placed(project.blueprint().whole(), 1, new Vector3f(0, -CubeModel.MIDDLE, 0));
	}

	/** Says how it's held and how it looks in a menu, when Blockbench doesn't. */
	private static JsonObject inHands(JsonObject model, Project project) {
		if (project.display() != null) model.add("display", project.display());
		else model.addProperty("parent", "minecraft:block/block");
		return model;
	}

	private static JsonObject block(PackFile file, Function<String, PackFile> pictures) {
		if (file.kind() != PackFile.Kind.PROJECT) {
			JsonObject model = model(file, pictures);
			if (!model.has("parent")) model.addProperty("parent", "minecraft:block/block");
			return model;
		}
		Project project = Blockbench.read(file, pictures);
		List<Cube> cubes = asBlock(project);
		if (CubeModel.scale(cubes) > 1) {
			throw new IllegalArgumentException(file.name() + " is too big for a block. It can be 3 blocks wide, and 2 blocks high. Without a block it can have any size: model(place, \""
					+ file.name() + "\")");
		}
		return inHands(CubeModel.write(cubes, Marks.NAMESPACE + ":" + paintings(file), false), project);
	}

	/** Blockbench doesn't know what the pictures will be called, so their names have to change. */
	private static JsonObject model(PackFile file, Function<String, PackFile> pictures) {
		JsonObject model;
		try {
			model = JsonParser.parseString(new String(file.content(), StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (JsonParseException | IllegalStateException e) {
			throw new IllegalArgumentException(file.name() + " isn't a model. Put the project of Blockbench itself in the folder, as a .bbmodel file.");
		}
		if (!model.has("elements") && !model.has("parent")) {
			throw new IllegalArgumentException(file.name() + " isn't a model for items and blocks. Put the project of Blockbench itself in the folder, as a .bbmodel file.");
		}
		if (model.get("textures") instanceof JsonObject textures) {
			String folder = file.name().substring(0, file.name().lastIndexOf('/') + 1);
			for (Map.Entry<String, JsonElement> texture : Map.copyOf(textures.asMap()).entrySet()) {
				if (!texture.getValue().isJsonPrimitive()) continue;
				String path = texture.getValue().getAsString();
				PackFile picture = path.startsWith("#") ? null : pictures.apply(folder + path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf(':')) + 1));
				if (picture != null) textures.addProperty(texture.getKey(), Marks.NAMESPACE + ":item/" + picture.key());
			}
		}
		return model;
	}

	/**
	 * @param files finds the pictures or the 3D model in the folder
	 * @param pictures finds the other pictures for a model
	 * @throws IllegalArgumentException when one of them isn't there
	 */
	void addBlock(Known block, Function<String, PackFile> files, Function<String, PackFile> pictures) {
		Look look = block.look();
		JsonObject model;
		if (look.isModel()) {
			model = block(files.apply(look.side()), pictures);
		} else {
			model = cube(look, files);
		}
		String name = "block/" + block.name();
		put(ASSETS + "models/" + name + ".json", model.toString());
		put(ASSETS + "items/" + name + ".json", itemModel(name));
		for (int i = 0; i < block.kinds().size(); i++) {
			String kind = block.kinds().get(i);
			int start = kind.indexOf('[');
			kinds.computeIfAbsent(kind.substring(kind.indexOf(':') + 1, start), _ -> new JsonObject())
					.add(kind.substring(start + 1, kind.length() - 1), look.isTurned() ? allWays(name) : variant(name, look.front() == null ? 0 : i));
		}
	}

	/** @param turns how often it's turned to the right */
	private static JsonObject variant(String model, int turns) {
		JsonObject variant = new JsonObject();
		variant.addProperty("model", Marks.NAMESPACE + ":" + model);
		if (turns > 0) variant.addProperty("y", 90 * turns);
		return variant;
	}

	/** The game takes one of them for each place, and always the same one there. */
	private static JsonArray allWays(String model) {
		JsonArray ways = new JsonArray();
		for (int i = 0; i < 4; i++) ways.add(variant(model, i));
		return ways;
	}

	private JsonObject cube(Look look, Function<String, PackFile> pictures) {
		String side = blockPicture(look.side(), pictures);
		JsonObject textures = new JsonObject();
		String shape = "cube_all";
		if (look.top() == null && look.bottom() == null && look.front() == null) {
			textures.addProperty("all", side);
		} else {
			shape = look.front() == null ? "cube_bottom_top" : "orientable_with_bottom";
			String top = look.top() == null ? side : blockPicture(look.top(), pictures);
			textures.addProperty("side", side);
			textures.addProperty("top", top);
			textures.addProperty("bottom", look.bottom() == null ? top : blockPicture(look.bottom(), pictures));
			if (look.front() != null) textures.addProperty("front", blockPicture(look.front(), pictures));
		}
		JsonObject model = new JsonObject();
		model.addProperty("parent", "minecraft:block/" + shape);
		model.add("textures", textures);
		return model;
	}

	/** Blocks and items don't share their pictures, so it's there twice. */
	private String blockPicture(String name, Function<String, PackFile> pictures) {
		NamespacedKey elsewhere = PackFolder.elsewhere(name);
		if (elsewhere != null) return elsewhere.getNamespace() + ":" + (elsewhere.getKey().contains("/") ? "" : "block/") + elsewhere.getKey();
		PackFile picture = pictures.apply(name);
		if (picture.kind() != PackFile.Kind.PICTURE) throw new IllegalArgumentException(name + " isn't a picture.");
		String path = "/" + picture.key() + ".png";
		put(ASSETS + "textures/block" + path, picture.forBlocks());
		byte[] animation = files.get(ASSETS + "textures/item" + path + ".mcmeta");
		if (animation != null) put(ASSETS + "textures/block" + path + ".mcmeta", animation);
		return Marks.NAMESPACE + ":block/" + picture.key();
	}

	/** Says what the kinds of mushroom blocks look like. The game takes that from several packs together, so all other kinds stay the same. */
	private void writeKinds() {
		kinds.forEach((block, own) -> {
			String path = "assets/minecraft/blockstates/" + block + ".json";
			JsonObject all = new JsonObject();
			byte[] others = files.get(path);
			if (others != null) {
				try {
					all = JsonParser.parseString(new String(others, StandardCharsets.UTF_8)).getAsJsonObject();
				} catch (JsonParseException | IllegalStateException e) {
					// The game couldn't use it either.
				}
			}
			JsonObject variants = all.get("variants") instanceof JsonObject said ? eachAlone(said) : new JsonObject();
			own.asMap().forEach(variants::add);
			all.add("variants", variants);
			put(path, all.toString());
		});
	}

	/** Someone's own pack can say something about several kinds at once, like "up=false". But no kind can be there twice. */
	private static JsonObject eachAlone(JsonObject variants) {
		JsonObject alone = new JsonObject();
		for (int bits = 0; bits < 1 << SIDES.size(); bits++) {
			int closed = bits;
			List<String> kind = IntStream.range(0, SIDES.size()).mapToObj(i -> SIDES.get(i) + "=" + ((closed >> i & 1) == 1)).toList();
			variants.asMap().entrySet().stream().filter(said -> said.getKey().isBlank() || kind.containsAll(List.of(said.getKey().split(",")))).findFirst()
					.ifPresent(said -> alone.add(String.join(",", kind), said.getValue()));
		}
		return alone;
	}

	byte[] zip() {
		writeKinds();
		if (!sounds.isEmpty()) {
			put(ASSETS + "sounds.json", sounds.entrySet().stream().map(sound -> "\"" + sound.getKey() + "\": " + sound.getValue())
					.collect(Collectors.joining(",\n", "{", "}")));
		}
		ByteArrayOutputStream zip = new ByteArrayOutputStream();
		try (ZipOutputStream output = new ZipOutputStream(zip)) {
			for (Map.Entry<String, byte[]> file : files.entrySet()) {
				ZipEntry entry = new ZipEntry(file.getKey());
				entry.setTimeLocal(DAY);
				byte[] content = file.getValue();
				if (file.getKey().endsWith(".png") || file.getKey().endsWith(".ogg")) {
					// They're as small as they get.
					CRC32 sum = new CRC32();
					sum.update(content);
					entry.setMethod(ZipEntry.STORED);
					entry.setSize(content.length);
					entry.setCrc(sum.getValue());
				}
				output.putNextEntry(entry);
				output.write(content);
				output.closeEntry();
			}
		} catch (IOException e) {
			throw new IllegalStateException("Nothing is written to a disk here", e);
		}
		return zip.toByteArray();
	}
}
