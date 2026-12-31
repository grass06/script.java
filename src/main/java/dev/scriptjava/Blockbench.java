package dev.scriptjava;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.scriptjava.Blueprint.Bone;
import dev.scriptjava.Blueprint.Cube;
import dev.scriptjava.Blueprint.End;
import dev.scriptjava.Blueprint.Face;
import dev.scriptjava.Blueprint.Frame;
import dev.scriptjava.Blueprint.Moment;
import dev.scriptjava.Blueprint.Movement;
import dev.scriptjava.Blueprint.Track;
import dev.scriptjava.Formula.UnreadableException;
import dev.scriptjava.Keyframes.Handles;
import dev.scriptjava.Keyframes.Key;
import dev.scriptjava.Keyframes.Way;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.DoubleFunction;
import java.util.function.Function;
import java.util.stream.Stream;
import org.bukkit.NamespacedKey;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Reads what Blockbench saves (.bbmodel), so that nobody has to export it: cubes, bones, pictures, and animations with sounds.
 * Groups are only bones when an animation moves them, or when they're a head. All others become a part of what's above them.
 */
final class Blockbench {
	/**
	 * @param textures its pictures, by the numbers that the faces say
	 * @param display how the item is held, worn and so on. Null when Blockbench doesn't say it
	 * @param isBlock whether it's made for an item or a block, so it's already in the right size for them
	 * @param problems what isn't in it, and why
	 */
	record Project(Blueprint blueprint, Map<Integer, Texture> textures, JsonObject display, boolean isBlock, List<String> problems) {}

	/**
	 * @param animation what the game has to know when there are several pictures below each other. Null for one that doesn't move
	 * @param isGlowing whether it's also bright in the dark
	 * @param width how wide Blockbench says that it is. That can be another number than its pixels
	 */
	record Texture(byte[] png, String animation, boolean isGlowing, float width, float height) {}

	/** A bone that isn't finished. */
	private record Part(String name, int parent, Frame start, Vector3f place, Vector3f turn, boolean isHead, List<Cube> cubes) {}

	/** What an animation does with the groups, by their ids. */
	private record Moves(String name, End end, double seconds, Map<String, Track> tracks, List<Moment> sounds) {}

	/**
	 * What a keyframe says.
	 *
	 * @param numbers three of them
	 * @param ways 1 or -1 for each
	 * @param isSize whether that's how big something is
	 */
	private record Point(List<Formula> numbers, Vector3f ways, boolean isSize) {
		boolean isFixed() {
			return numbers.stream().allMatch(Formula::isFixed);
		}

		Vector3f at(double time) {
			Vector3f found = new Vector3f();
			for (int i = 0; i < 3; i++) {
				float number = (float) numbers.get(i).at(time);
				found.setComponent(i, isSize && number == 0 ? SMALLEST : number);
			}
			return found.mul(ways);
		}
	}

	private static final List<String> SIDES = List.of("north", "south", "west", "east", "up", "down");
	/** Other things that people build with. The rest are only points and helpers that nobody sees. */
	private static final Set<String> SHAPES = Set.of("mesh", "texture_mesh", "billboard", "spline");
	/** Nobody sees what's in the group with this name. It says how big the model is. */
	private static final String HITBOX = "hitbox";
	/** These formats can have several pictures below each other. */
	private static final Set<String> WITH_FILMS = Set.of("free", "java_block");
	private static final int FULL_LIGHT = 15;
	/** In the resource pack, a picture is always so wide and high. */
	private static final float PICTURE = 16;
	/** What's nothing at all would confuse the game. */
	private static final float SMALLEST = 0.00001f;
	private static final int NAMES_SHOWN = 5;

	private final PackFile file;
	private final Function<String, PackFile> files;
	private final Function<String, NamespacedKey> sounds;
	private final JsonObject json;
	private final String format;
	private final Map<String, JsonObject> elements = new LinkedHashMap<>();
	private final Map<String, JsonObject> groups = new HashMap<>();
	private final Map<Integer, Texture> textures = new TreeMap<>();
	/** Names that its formulas can use. */
	private final Map<String, Formula> known = new HashMap<>();
	private final Set<String> problems = new LinkedHashSet<>();
	/** The names of everything that's no cube. */
	private final List<String> others = new ArrayList<>();

	private final List<Part> parts = new ArrayList<>();
	/** Which part a group is, by the id of the group. */
	private final Map<String, Integer> numbers = new HashMap<>();
	/** The ids of all cubes that are somewhere in the tree. */
	private final Set<String> used = new HashSet<>();
	/** Null when it has none. */
	private Cube hitbox;

	private Blockbench(PackFile file, Function<String, PackFile> files, Function<String, NamespacedKey> sounds, JsonObject json) {
		this.file = file;
		this.files = files;
		this.sounds = sounds;
		this.json = json;
		format = text(json.getAsJsonObject("meta"), "model_format", "java_block");
	}

	/** For when nobody needs its sounds. */
	static Project read(PackFile file, Function<String, PackFile> files) {
		return read(file, files, _ -> null);
	}

	/**
	 * @param files finds other pictures in the folder, for a project that doesn't have its own
	 * @param sounds finds the sounds of its animations. Null for one that isn't there
	 * @throws IllegalArgumentException when it can't be read, with the reason
	 */
	static Project read(PackFile file, Function<String, PackFile> files, Function<String, NamespacedKey> sounds) {
		try {
			return new Blockbench(file, files, sounds, json(file.name(), file.content())).project();
		} catch (IllegalStateException | ClassCastException | UnsupportedOperationException | NumberFormatException | NullPointerException
				| IndexOutOfBoundsException e) {
			throw broken(file.name());
		}
	}

	/** @throws IllegalArgumentException when it's something else */
	static JsonObject json(String name, byte[] content) {
		String text = new String(content, StandardCharsets.UTF_8);
		if (text.startsWith("<lz>")) {
			throw new IllegalArgumentException(name + " is compressed, and only Blockbench can read that. Turn that off in its settings, and save the project again.");
		}
		try {
			if (JsonParser.parseString(text) instanceof JsonObject json && json.get("meta") instanceof JsonObject) return json;
		} catch (JsonParseException e) {
			// The message is the same.
		}
		throw broken(name);
	}

	private static IllegalArgumentException broken(String name) {
		return new IllegalArgumentException(name + " isn't a project of Blockbench, or it's broken.");
	}

	private Project project() {
		for (JsonElement entry : list(json, json.has("elements") ? "elements" : "cubes")) {
			JsonObject element = entry.getAsJsonObject();
			elements.put(id(element).isEmpty() ? "number " + elements.size() : id(element), element);
		}
		for (JsonElement group : list(json, "groups")) groups.put(id(group.getAsJsonObject()), group.getAsJsonObject());
		JsonArray tree = list(json, "outliner");
		findGroups(tree);
		List<Moves> moves = moves();
		Set<String> moving = new HashSet<>();
		moves.forEach(movement -> moving.addAll(movement.tracks.keySet()));

		// Minecraft's blocks have their middle somewhere else.
		boolean isBlock = format.equals("java_block");
		Vector3f middle = isBlock ? new Vector3f(Blueprint.BLOCK / 2f, 0, Blueprint.BLOCK / 2f) : new Vector3f();
		parts.add(new Part("", -1, Frame.START, new Vector3f(), new Vector3f(), false, new ArrayList<>()));
		addAll(tree, 0, Frame.START, middle, moving);
		elements.forEach((id, element) -> {
			if (!used.contains(id)) add(element, 0, Frame.START, middle);
		});
		if (parts.stream().allMatch(part -> part.cubes.isEmpty())) throw new IllegalArgumentException(file.name() + " has no cubes.");
		tellOthers();

		Map<String, Movement> movements = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		for (Moves movement : moves) {
			Map<Integer, Track> tracks = new HashMap<>();
			movement.tracks.forEach((group, track) -> {
				Integer number = numbers.get(group);
				if (number != null) tracks.put(number, track);
			});
			movements.putIfAbsent(movement.name, new Movement(movement.name, movement.end, movement.seconds, tracks, movement.sounds));
		}
		JsonObject display = json.get("display") instanceof JsonObject said && !said.isEmpty() ? said : null;
		return new Project(blueprint(movements), textures, display, isBlock, List.copyOf(problems));
	}

	private Blueprint blueprint(Map<String, Movement> movements) {
		List<Bone> bones = new ArrayList<>();
		for (Part part : parts) {
			NamespacedKey look = part.cubes.isEmpty() ? null : new NamespacedKey(Marks.NAMESPACE, "bone/" + file.key() + "/" + bones.size());
			bones.add(new Bone(part.name, part.parent, part.start, part.place, part.turn, part.isHead, part.cubes, look, CubeModel.scale(part.cubes)));
		}
		// Its sounds can come and go without a change in this file.
		String version = PackFolder.hash(file.content()) + movements.values().stream().map(Movement::sounds).toList().hashCode();
		Blueprint blueprint = new Blueprint(version, file.name(), bones, movements, 0, 0);
		Vector3f[] around = CubeModel.around(hitbox == null ? blueprint.whole() : List.of(hitbox));
		float width = Math.max(around[1].x - around[0].x, around[1].z - around[0].z);
		return new Blueprint(version, file.name(), bones, movements, width, Math.max(around[1].y, 1));
	}

	/** Before version 5, everything about the groups was in the tree. */
	private void findGroups(JsonArray tree) {
		for (JsonElement entry : tree) {
			if (!(entry instanceof JsonObject group)) continue;
			if (group.has("name")) groups.put(id(group), group);
			findGroups(children(group));
		}
	}

	private static JsonArray children(JsonObject group) {
		return list(group, group.has("children") ? "children" : "content");
	}

	/**
	 * @param tree ids of elements, and groups
	 * @param part the number of the bone that they belong to
	 * @param frame where the group above is, seen from that bone
	 * @param origin the same place in the whole project, because Blockbench counts everything from its middle
	 */
	private void addAll(JsonArray tree, int part, Frame frame, Vector3f origin, Set<String> moving) {
		for (JsonElement entry : tree) {
			if (!(entry instanceof JsonObject item)) {
				JsonObject element = elements.get(entry.getAsString());
				if (element == null) continue;
				used.add(entry.getAsString());
				add(element, part, frame, origin);
				continue;
			}
			JsonObject group = groups.getOrDefault(id(item), item);
			String name = text(group, "name", "");
			if (!is(group, "export", true)) {
				leaveOut(children(item));
				continue;
			}
			if (name.equalsIgnoreCase(HITBOX)) {
				hitbox(children(item), origin);
				continue;
			}
			Vector3f place = vector(group.get("origin"), 0);
			Vector3f turn = vector(group.get("rotation"), 0);
			if (isOlderThan(3, 2)) turn.z = -turn.z;
			Vector3f away = new Vector3f(place).sub(origin);
			boolean isHead = isHead(name) && !isInHead(part);
			if (isHead || moving.contains(id(item))) {
				parts.add(new Part(name, part, frame, away, turn, isHead, new ArrayList<>()));
				numbers.put(id(item), parts.size() - 1);
				addAll(children(item), parts.size() - 1, Frame.START, place, moving);
			} else {
				addAll(children(item), part, frame.inside(new Frame(away, Blueprint.turned(turn))), place, moving);
			}
		}
	}

	private void leaveOut(JsonArray tree) {
		for (JsonElement entry : tree) {
			if (entry instanceof JsonObject group) leaveOut(children(group));
			else used.add(entry.getAsString());
		}
	}

	private void hitbox(JsonArray tree, Vector3f origin) {
		leaveOut(tree);
		for (JsonElement entry : tree) {
			JsonObject element = entry.isJsonPrimitive() ? elements.get(entry.getAsString()) : null;
			if (element == null || !element.has("from")) continue;
			Vector3f from = vector(element.get("from"), 0);
			Vector3f to = vector(element.get("to"), 0);
			Vector3f all = hitbox == null ? new Vector3f() : hitbox.size();
			// It's always around the middle, like the game wants it.
			all.max(new Vector3f(to).sub(from)).max(new Vector3f(0, to.y - origin.y, 0));
			hitbox = new Cube(new Frame(new Vector3f(0, all.y / 2, 0), new Quaternionf()), all, 0, null, List.of());
		}
	}

	/** Also the names that others use for it. */
	private static boolean isHead(String name) {
		String small = name.toLowerCase(Locale.ROOT);
		return small.equals("head") || small.startsWith("h_") || small.startsWith("hi_");
	}

	private boolean isInHead(int part) {
		for (int i = part; i >= 0; i = parts.get(i).parent) if (parts.get(i).isHead) return true;
		return false;
	}

	private void tellOthers() {
		if (others.isEmpty()) return;
		String names = String.join(", ", others.subList(0, Math.min(others.size(), NAMES_SHOWN))) + (others.size() > NAMES_SHOWN ? " ..." : "");
		problems.add(file.name() + (others.size() == 1
				? " has something that's no cube (" + names + "). The game can only show cubes, so it isn't there."
				: " has " + others.size() + " things that are no cubes (" + names + "). The game can only show cubes, so they aren't there."));
	}

	private void add(JsonObject cube, int part, Frame frame, Vector3f origin) {
		if (!is(cube, "export", true)) return;
		String type = text(cube, "type", "cube");
		if (!type.equals("cube")) {
			if (SHAPES.contains(type)) others.add(text(cube, "name", type));
			return;
		}
		Vector3f from = vector(cube.get("from"), 0);
		Vector3f to = vector(cube.get("to"), 0);
		Vector3f size = new Vector3f(to).sub(from).mul(vector(cube.get("stretch"), 1)).add(new Vector3f(2 * number(cube, "inflate", 0)));
		Vector3f pivot = vector(cube.get("origin"), 0);
		Vector3f away = new Vector3f(from).add(to).div(2).sub(pivot);
		Quaternionf turn = Blueprint.turned(vector(cube.get("rotation"), 0));
		if (is(cube, "rescale", false)) {
			for (int axis = 0; axis < 3; axis++) {
				Vector3f turned = turn.transform(new Vector3f().setComponent(axis, 1)).absolute();
				float bigger = 1 / Math.max(turned.x, Math.max(turned.y, turned.z));
				size.setComponent(axis, size.get(axis) * bigger);
				away.setComponent(axis, away.get(axis) * bigger);
			}
		}
		Frame middle = frame.inside(new Frame(turn.transform(away).add(pivot).sub(origin), turn));

		List<Face> usual = new ArrayList<>();
		List<Face> glowing = new ArrayList<>();
		for (String side : SIDES) {
			Face face = face(cube, side, size);
			if (face != null) (textures.get(face.picture()).isGlowing ? glowing : usual).add(face);
		}
		List<Cube> cubes = parts.get(part).cubes;
		String shade = text(cube, "shade_direction_override", null);
		// Long ago that meant something else for cubes whose pictures are in one piece.
		boolean isOldMirror = isOlderThan(4, 5) && is(json.getAsJsonObject("meta"), "box_uv", false);
		if (shade == null && !is(cube, "shade", true) && !isOldMirror) shade = "up";
		if (!usual.isEmpty()) cubes.add(new Cube(middle, size, Math.clamp((int) number(cube, "light_emission", 0), 0, FULL_LIGHT), shade, usual));
		if (!glowing.isEmpty()) cubes.add(new Cube(middle, size, FULL_LIGHT, "up", glowing));
	}

	/** Null when nobody can see anything there. */
	private Face face(JsonObject cube, String side, Vector3f size) {
		if (!(cube.get("faces") instanceof JsonObject faces) || !(faces.get(side) instanceof JsonObject face) || !is(face, "enabled", true)) return null;
		float area = switch (side) {
			case "north", "south" -> size.x * size.y;
			case "west", "east" -> size.z * size.y;
			default -> size.x * size.z;
		};
		JsonElement said = face.get("texture");
		if (area == 0 || said instanceof JsonNull) return null;
		int number = number(said);
		Texture texture = texture(number);
		JsonArray uv = face.getAsJsonArray("uv");
		float[] corners = new float[4];
		for (int i = 0; i < corners.length; i++) {
			float all = i % 2 == 0 ? texture.width : texture.height;
			// What's outside would be a part of other pictures.
			corners[i] = Math.clamp(uv.get(i).getAsFloat() * PICTURE / all, 0, PICTURE);
		}
		return new Face(side, corners, Math.floorMod((int) number(face, "rotation", 0), 360), number);
	}

	/** Of the picture on a face. When it doesn't say one, it's the first. */
	private int number(JsonElement said) {
		JsonArray all = list(json, "textures");
		if (all.isEmpty()) throw new IllegalArgumentException(file.name() + " has no picture. Paint it in Blockbench first.");
		if (!(said instanceof JsonPrimitive primitive) || primitive.isBoolean()) return 0;
		if (primitive.isNumber()) return primitive.getAsInt() >= 0 && primitive.getAsInt() < all.size() ? primitive.getAsInt() : 0;
		for (int i = 0; i < all.size(); i++) if (id(all.get(i).getAsJsonObject()).equals(primitive.getAsString())) return i;
		return 0;
	}

	private Texture texture(int number) {
		Texture known = textures.get(number);
		if (known != null) return known;
		JsonObject about = list(json, "textures").get(number).getAsJsonObject();
		String name = text(about, "name", "texture");
		PackFile picture = picture(name, text(about, "source", ""));
		JsonObject resolution = json.get("resolution") instanceof JsonObject said ? said : new JsonObject();
		// Only here, each picture can have its own size.
		JsonObject size = format.equals("free") && number(about, "uv_width", 0) > 0 ? about : resolution;
		float width = number(size, size == about ? "uv_width" : "width", PICTURE);
		float height = number(size, size == about ? "uv_height" : "height", PICTURE);
		Texture texture = new Texture(picture.content(), film(about, picture, width, height), text(about, "render_mode", "").equals("emissive"), width, height);
		textures.put(number, texture);
		return texture;
	}

	private PackFile picture(String name, String source) {
		if (source.startsWith("data:")) {
			return PackFile.of(file.name() + "/" + name.replaceFirst("\\.[^.]*$", "") + ".png", Base64.getMimeDecoder().decode(source.substring(source.indexOf(',') + 1)));
		}
		PackFile near = files.apply(file.name().substring(0, file.name().lastIndexOf('/') + 1) + name.replaceFirst("\\.[^.]*$", ""));
		if (near == null) throw new IllegalArgumentException(file.name() + " needs the picture " + name + ", and that isn't there. Put it into the same folder.");
		return near;
	}

	/** Several pictures below each other, one after the other. */
	private String film(JsonObject about, PackFile picture, float width, float height) {
		if (!WITH_FILMS.contains(format)) return null;
		int count = (int) Math.ceil(width / height * picture.height() / picture.width() - 0.05);
		if (count <= 1) return null;
		JsonObject animation = new JsonObject();
		animation.addProperty("frametime", Math.max(1, (int) number(about, "frame_time", 1)));
		animation.addProperty("width", picture.width());
		animation.addProperty("height", Math.max(1, Math.round(picture.width() * height / width)));
		if (is(about, "frame_interpolate", false)) animation.addProperty("interpolate", true);
		JsonArray order = order(about, count);
		if (!order.isEmpty()) animation.add("frames", order);
		JsonObject film = new JsonObject();
		film.add("animation", animation);
		return film.toString();
	}

	/** Empty when they just come one after the other. */
	private static JsonArray order(JsonObject about, int count) {
		JsonArray order = new JsonArray();
		switch (text(about, "frame_order_type", "loop")) {
			case "backwards" -> {
				for (int i = count - 1; i >= 0; i--) order.add(i);
			}
			case "back_and_forth" -> {
				for (int i = 0; i < 2 * count - 2; i++) order.add(i < count ? i : 2 * count - 2 - i);
			}
			case "custom" -> {
				for (String frame : text(about, "frame_order", "").trim().split("\\s+")) {
					if (!frame.matches("\\d+(:\\d+)?")) continue;
					String[] said = frame.split(":");
					JsonObject withTime = new JsonObject();
					withTime.addProperty("index", Integer.parseInt(said[0]));
					if (said.length == 1) order.add(Integer.parseInt(said[0]));
					else {
						withTime.addProperty("time", Integer.parseInt(said[1]));
						order.add(withTime);
					}
				}
			}
			default -> {
				// Nothing to say.
			}
		}
		return order;
	}

	private List<Moves> moves() {
		for (String line : text(json, "animation_variable_placeholders", "").lines().toList()) {
			String[] said = line.split("=", 2);
			try {
				if (said.length == 2) known.put(said[0].strip().toLowerCase(Locale.ROOT), Formula.read(said[1], known));
			} catch (UnreadableException e) {
				// It's a slider that's only there in Blockbench, so it's 0.
			}
		}
		List<Moves> found = new ArrayList<>();
		for (JsonElement entry : list(json, "animations")) {
			JsonObject about = entry.getAsJsonObject();
			String name = text(about, "name", "").trim();
			if (name.isEmpty()) continue;
			try {
				found.add(moves(name, about));
			} catch (UnreadableException e) {
				problems.add("The animation " + name + " of " + file.name() + " has a formula that only works in other programs, so it isn't there: " + e.getMessage());
			}
		}
		return found;
	}

	private Moves moves(String name, JsonObject about) throws UnreadableException {
		End end = switch (text(about, "loop", "once")) {
			case "loop", "true" -> End.AGAIN;
			case "hold" -> End.STAY;
			default -> End.NORMAL;
		};
		double last = 0;
		Map<String, Track> tracks = new HashMap<>();
		JsonObject animators = about.get("animators") instanceof JsonObject said ? said : new JsonObject();
		for (Map.Entry<String, JsonElement> entry : animators.asMap().entrySet()) {
			boolean isList = entry.getValue().isJsonArray();
			JsonObject animator = isList ? new JsonObject() : entry.getValue().getAsJsonObject();
			String group = group(entry.getKey(), text(animator, "name", entry.getKey()));
			if (group == null || !text(animator, "type", "bone").equals("bone")) continue;
			JsonArray keyframes = isList ? entry.getValue().getAsJsonArray() : list(animator, "keyframes");
			for (JsonElement keyframe : keyframes) last = Math.max(last, number(keyframe.getAsJsonObject(), "time", 0));
			Keyframes turn = keyframes(keyframes, "rotation", end, 0);
			Keyframes move = keyframes(keyframes, "position", end, 0);
			Keyframes size = keyframes(keyframes, "scale", end, 1);
			if (turn != null || move != null || size != null) tracks.put(group, new Track(turn, move, size));
		}
		List<Moment> sounds = sounds(name, animators);
		for (Moment sound : sounds) last = Math.max(last, sound.seconds());
		double seconds = number(about, "length", 0);
		return new Moves(name, end, seconds > 0 ? seconds : last, tracks, sounds);
	}

	/** What's under "Effects" in the timeline. */
	private List<Moment> sounds(String animation, JsonObject animators) {
		List<Moment> found = new ArrayList<>();
		if (!(animators.get("effects") instanceof JsonObject effects)) return found;
		for (JsonElement entry : list(effects, "keyframes")) {
			JsonObject keyframe = entry.getAsJsonObject();
			if (!text(keyframe, "channel", "").equals("sound")) continue;
			for (JsonElement point : list(keyframe, "data_points")) {
				NamespacedKey sound = sound(animation, point.getAsJsonObject());
				if (sound != null) found.add(new Moment(number(keyframe, "time", 0), sound));
			}
		}
		return found;
	}

	private NamespacedKey sound(String animation, JsonObject point) {
		String place = text(point, "file", "");
		// In a browser that's what's in the file, and not where it is.
		List<String> names = Stream.of(text(point, "effect", ""), place.startsWith("data:") ? "" : place).filter(name -> !name.isBlank()).toList();
		for (String name : names) if (sounds.apply(name.strip()) instanceof NamespacedKey found) return found;
		if (!names.isEmpty()) {
			problems.add("There's no sound \"" + names.getFirst() + "\" for the animation " + animation + " of " + file.name()
					+ ". It can be a file in the folder pack, like roar.ogg, or a sound of the game, like entity.iron_golem.attack.");
		}
		return null;
	}

	/** The id of a group. Some programs only write its name. Null when there's no such group. */
	private String group(String id, String name) {
		if (groups.containsKey(id)) return id;
		return groups.entrySet().stream().filter(group -> text(group.getValue(), "name", "").equalsIgnoreCase(name)).map(Map.Entry::getKey).findFirst().orElse(null);
	}

	/**
	 * @param channel what they change
	 * @param nothing the number that changes nothing
	 * @return null when nothing changes
	 */
	private Keyframes keyframes(JsonArray all, String channel, End end, float nothing) throws UnreadableException {
		List<DoubleFunction<Key>> keys = new ArrayList<>();
		boolean isFixed = true;
		// Before version 5, two directions were the other way around.
		boolean isOld = isOlderThan(5, 0);
		Vector3f ways = new Vector3f(isOld && !channel.equals("scale") ? -1 : 1, isOld && channel.equals("rotation") ? -1 : 1, 1);
		for (JsonElement entry : all) {
			JsonObject keyframe = entry.getAsJsonObject();
			if (!text(keyframe, "channel", "").equals(channel)) continue;
			JsonArray points = list(keyframe, "data_points");
			if (points.isEmpty()) continue;
			Point before = point(points.get(0).getAsJsonObject(), nothing, ways);
			Point after = points.size() < 2 ? before : point(points.get(1).getAsJsonObject(), nothing, ways);
			isFixed &= before.isFixed() && after.isFixed();
			Way way = switch (text(keyframe, "interpolation", "linear")) {
				case "catmullrom" -> Way.SMOOTH;
				case "bezier" -> Way.BEZIER;
				case "step" -> Way.STEP;
				default -> Way.LINEAR;
			};
			Handles handles = way != Way.BEZIER ? null : new Handles(
					vector(keyframe.get("bezier_left_time"), -0.1f), vector(keyframe.get("bezier_left_value"), 0).mul(ways),
					vector(keyframe.get("bezier_right_time"), 0.1f), vector(keyframe.get("bezier_right_value"), 0).mul(ways));
			float time = number(keyframe, "time", 0);
			keys.add(now -> new Key(time, before.at(now), after.at(now), way, handles));
		}
		if (keys.isEmpty()) return null;
		DoubleFunction<List<Key>> formulas = now -> keys.stream().map(key -> key.apply(now)).toList();
		if (!isFixed) return new Keyframes(formulas, end == End.AGAIN);
		Keyframes keyframes = new Keyframes(formulas.apply(0), end == End.AGAIN);
		return keyframes.isAlways(nothing) ? null : keyframes;
	}

	private Point point(JsonObject point, float nothing, Vector3f ways) throws UnreadableException {
		List<Formula> numbers = new ArrayList<>();
		for (String direction : List.of("x", "y", "z")) {
			String said = text(point, direction, "");
			numbers.add(said.isBlank() ? Formula.of(nothing) : Formula.read(said, known));
		}
		return new Point(numbers, ways, nothing == 1);
	}

	private boolean isOlderThan(int major, int minor) {
		JsonObject meta = json.getAsJsonObject("meta");
		String[] version = text(meta, "format_version", text(meta, "format", "0")).split("\\.");
		int first = Integer.parseInt(version[0]);
		int second = version.length < 2 ? 0 : Integer.parseInt(version[1]);
		return first != major ? first < major : second < minor;
	}

	private static String id(JsonObject about) {
		return text(about, "uuid", "");
	}

	private static JsonArray list(JsonObject about, String name) {
		return about.get(name) instanceof JsonArray list ? list : new JsonArray();
	}

	private static String text(JsonObject about, String name, String otherwise) {
		return about.get(name) instanceof JsonPrimitive said ? said.getAsString() : otherwise;
	}

	private static boolean is(JsonObject about, String name, boolean otherwise) {
		return about.get(name) instanceof JsonPrimitive said ? said.getAsBoolean() : otherwise;
	}

	private static float number(JsonObject about, String name, float otherwise) {
		return about.get(name) instanceof JsonPrimitive said && said.isNumber() ? said.getAsFloat() : otherwise;
	}

	/** @param otherwise for each number that isn't there */
	private static Vector3f vector(JsonElement said, float otherwise) {
		Vector3f found = new Vector3f(otherwise);
		if (!(said instanceof JsonArray numbers)) return found;
		for (int i = 0; i < Math.min(3, numbers.size()); i++) {
			if (numbers.get(i) instanceof JsonPrimitive) found.setComponent(i, numbers.get(i).getAsFloat());
		}
		return found;
	}
}
