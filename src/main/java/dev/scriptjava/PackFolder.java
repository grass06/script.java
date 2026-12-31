package dev.scriptjava;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.scriptjava.BlockKinds.Known;
import dev.scriptjava.Blockbench.Project;
import dev.scriptjava.PackFile.Kind;
import dev.scriptjava.SourceFolder.Stamp;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;

/**
 * The folder "pack": pictures, sounds and 3D models that the game doesn't have. Players get them in a resource pack, and this
 * makes a new one when a file changed. Scripts say the name of a file, and this knows what it's called in the pack.
 */
final class PackFolder {
	/**
	 * What players download.
	 *
	 * @param content like "3 files, 1 block, 20 KB"
	 */
	record Pack(byte[] zip, String hash, String content) {}

	private static final String PLACE = "the folder plugins/script.java/pack";
	/** The console says it when something is wrong with one of these. Other files can be in the folder too. */
	static final Set<String> USED = Set.of("png", "jpg", "jpeg", "gif", "bmp", "ogg", "json", "mp3", "wav", "flac", "m4a", "bbmodel");
	private static final String ABOUT = "pack.mcmeta";
	/** Players hold these like a sword. */
	private static final Pattern TOOLS = Pattern.compile(
			".*_(SWORD|AXE|PICKAXE|SHOVEL|HOE|SPEAR|ON_A_STICK)|STICK|DEBUG_STICK|BLAZE_ROD|BREEZE_ROD|FISHING_ROD|BONE|BAMBOO|MACE");
	private static final int MENU_TITLE = 13;

	/** The one of this server. Null only in tests. */
	static volatile PackFolder current;

	private final Path path;
	private final Consumer<String> log;
	/** The own blocks of scripts. They're in the pack too. */
	private final Supplier<Collection<Known>> blocks;
	/** Whether the game has a sound with this name. */
	private final Predicate<NamespacedKey> sounds;
	/** By their names. Their content isn't there any more. */
	private volatile Map<String, PackFile> files = Map.of();
	/** What the projects of Blockbench look like in the world, by the names of their files. */
	private volatile Map<String, Blueprint> blueprints = Map.of();
	private volatile Pack pack;
	/** What isn't in it, and why. */
	private volatile List<String> problems = List.of();
	/** How the files were when they were read, and at the last look. */
	private Map<String, Stamp> read = Map.of();
	private Map<String, Stamp> lastLook = Map.of();
	private long nextLook;

	PackFolder(Path path, Consumer<String> log) {
		this(path, log, List::of, _ -> true);
	}

	/** @param blocks other threads ask for them too, like for the sounds */
	PackFolder(Path path, Consumer<String> log, Supplier<Collection<Known>> blocks, Predicate<NamespacedKey> sounds) {
		this.path = path;
		this.log = log;
		this.blocks = blocks;
		this.sounds = sounds;
	}

	/** Null when there's nothing in the folder. */
	Pack pack() {
		return pack;
	}

	/** What isn't in it because something is wrong with it. */
	List<String> problems() {
		return problems;
	}

	/**
	 * Reads all files. What Minecraft can't use is left out, and the console says why.
	 *
	 * @return whether the pack is another one now
	 */
	synchronized boolean read() {
		List<String> problems = new ArrayList<>();
		Map<String, byte[]> contents = new TreeMap<>();
		try {
			read = look();
			for (String name : read.keySet()) contents.put(name, Files.readAllBytes(path.resolve(name)));
		} catch (IOException e) {
			// It's probably being changed, so the next look sees something else.
			read = Map.of();
			log.accept("Can't read " + PLACE + " (" + Variables.reason(e) + ").");
			return false;
		}

		PackWriter writer = new PackWriter();
		int count = 0;
		Set<String> whole = wholeFolders(contents.get(ABOUT));
		Map<String, PackFile> found = new HashMap<>();
		Set<String> taken = new HashSet<>();
		for (Map.Entry<String, byte[]> file : contents.entrySet()) {
			String name = file.getKey();
			if (isWhole(name, whole)) {
				writer.put(name, file.getValue());
				count++;
				continue;
			}
			if (!USED.contains(ending(name))) continue;
			try {
				PackFile used = PackFile.of(name, file.getValue());
				if (!taken.add(used.kind() + used.key())) {
					throw new IllegalArgumentException(name + " has the same name as another file for Minecraft, so it isn't there. Give it another name.");
				}
				found.put(name, used);
			} catch (IllegalArgumentException e) {
				problems.add(e.getMessage());
			}
		}
		Map<String, Blueprint> projects = new HashMap<>();
		for (PackFile file : List.copyOf(found.values())) {
			try {
				if (file.kind() == Kind.PROJECT) {
					Project project = Blockbench.read(file, name -> pictureOf(name, found), name -> soundOf(name, found));
					writer.addProject(file, project);
					projects.put(file.name(), project.blueprint().withoutCubes());
					problems.addAll(project.problems());
				} else {
					writer.add(file, name -> pictureOf(name, found));
				}
				byte[] animation = contents.get(file.name() + ".mcmeta");
				if (animation != null) writer.animate(file, animation);
				count++;
			} catch (IllegalArgumentException e) {
				problems.add(e.getMessage());
				found.remove(file.name());
			}
		}
		int ownBlocks = 0;
		for (Known block : blocks.get()) {
			try {
				writer.addBlock(block, name -> find(name, found), name -> pictureOf(name, found));
				ownBlocks++;
			} catch (IllegalArgumentException e) {
				problems.add("Players can't see the block " + block.name() + ": " + e.getMessage());
			}
		}
		problems.sort(null);
		problems.forEach(log);
		this.problems = List.copyOf(problems);
		found.replaceAll((_, file) -> new PackFile(file.name(), file.kind(), file.key(), file.width(), file.height(), null));
		files = Map.copyOf(found);
		blueprints = Map.copyOf(projects);
		String content = Stream.of(count == 0 ? "" : Plural.of(count, "file"), ownBlocks == 0 ? "" : Plural.of(ownBlocks, "block"))
				.filter(what -> !what.isEmpty()).collect(Collectors.joining(", "));
		return change(content.isEmpty() ? null : writer.zip(), content);
	}

	private boolean change(byte[] zip, String content) {
		String hash = zip == null ? null : hash(zip);
		String before = pack == null ? null : pack.hash;
		if (hash == null ? before == null : hash.equals(before)) return false;
		pack = zip == null ? null : new Pack(zip, hash, content + ", " + size(zip.length));
		log.accept(zip == null ? "There's no resource pack for players any more." : "The resource pack for players is ready: " + pack.content + ".");
		return true;
	}

	private static String size(int bytes) {
		return bytes < 1_000_000 ? Math.ceilDiv(bytes, 1000) + " KB" : String.format(Locale.ROOT, "%.1f MB", bytes / 1e6);
	}

	/** Always the same for the same content. */
	static String hash(byte[] content) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(content));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("Every Java has it", e);
		}
	}

	/** Models say the names of pictures without the ending. */
	private static PackFile pictureOf(String name, Map<String, PackFile> files) {
		PackFile near = files.get(name + ".png");
		return near != null ? near : files.get(name.substring(name.lastIndexOf('/') + 1) + ".png");
	}

	/** What an animation plays: a file in this folder, also without its ending, or a sound of the game. Null when it isn't there. */
	private NamespacedKey soundOf(String name, Map<String, PackFile> files) {
		String clean = name.replace('\\', '/');
		// Blockbench remembers where it was on someone's computer.
		String last = clean.substring(clean.lastIndexOf('/') + 1);
		for (String each : List.of(clean, clean + ".ogg", last, last + ".ogg")) {
			if (files.get(each) instanceof PackFile file && file.kind() == Kind.SOUND) return key(file.key());
		}
		NamespacedKey key = clean.contains(":/") ? null : NamespacedKey.fromString(clean);
		return key != null && (!key.getNamespace().equals(NamespacedKey.MINECRAFT) || sounds.test(key)) ? key : null;
	}

	/** A resource pack that someone made with something else can be in the folder too. Its files stay as they are. */
	private static Set<String> wholeFolders(byte[] about) {
		Set<String> folders = new HashSet<>(Set.of("assets"));
		if (about == null) return folders;
		try {
			JsonElement overlays = JsonParser.parseString(new String(about, StandardCharsets.UTF_8)).getAsJsonObject().get("overlays");
			if (overlays == null) return folders;
			for (JsonElement entry : overlays.getAsJsonObject().getAsJsonArray("entries")) {
				folders.add(entry.getAsJsonObject().get("directory").getAsString());
			}
		} catch (JsonParseException | IllegalStateException | NullPointerException e) {
			// Then the game says what's wrong with it.
		}
		return folders;
	}

	private static boolean isWhole(String name, Set<String> folders) {
		return name.equals(ABOUT) || name.equals("pack.png") || name.contains("/") && folders.contains(name.substring(0, name.indexOf('/')));
	}

	static String ending(String name) {
		return name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
	}

	/**
	 * Reads it again when someone changed something in it. Call this every now and then.
	 *
	 * @return whether the pack is another one now
	 */
	synchronized boolean lookForChanges() {
		long start = System.nanoTime();
		if (start - nextLook < 0) return false;
		try {
			Map<String, Stamp> now = look();
			// Someone can still be copying files.
			boolean settled = now.equals(lastLook);
			lastLook = now;
			return settled && !now.equals(read) && read();
		} catch (IOException e) {
			// The next look may work again.
			return false;
		} finally {
			long end = System.nanoTime();
			// With thousands of files it takes a while, so it looks less often.
			nextLook = end + (end - start) * 50;
		}
	}

	private Map<String, Stamp> look() throws IOException {
		Map<String, Stamp> found = new HashMap<>();
		if (Files.notExists(path)) return found;
		Files.walkFileTree(path, Set.of(FileVisitOption.FOLLOW_LINKS), Integer.MAX_VALUE, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) {
				return !folder.equals(path) && isHidden(folder) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
				if (attributes.isRegularFile() && !isHidden(file)) {
					found.put(path.relativize(file).toString().replace('\\', '/'), new Stamp(attributes.lastModifiedTime(), attributes.size()));
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path file, IOException error) {
				return FileVisitResult.CONTINUE;
			}
		});
		return found;
	}

	private static boolean isHidden(Path file) {
		return file.getFileName().toString().startsWith(".");
	}

	private PackFile find(String name) {
		return find(name, files);
	}

	private PackFile find(String name, Map<String, PackFile> files) {
		String clean = name.replace('\\', '/');
		PackFile known = files.get(clean);
		if (known != null) return known;
		Path file = path.resolve(clean);
		if (!Files.isRegularFile(file)) throw new IllegalArgumentException(missing(clean, files));
		try {
			// It's so new that the pack doesn't have it yet.
			return PackFile.of(clean, Files.readAllBytes(file));
		} catch (IOException e) {
			throw new IllegalArgumentException("Can't read " + name + " in " + PLACE + ".");
		}
	}

	private String missing(String name, Map<String, PackFile> files) {
		String start = "There's no \"" + name + "\" in " + PLACE + ". ";
		if (Files.isRegularFile(path.resolveSibling("pictures").resolve(name))) return start + "It's in the folder pictures, but that one is for maps.";
		return start + (files.isEmpty() ? "It has no files yet." : files.keySet().stream().sorted().limit(20).collect(Collectors.joining(", ", "It has ", ".")));
	}

	private PackFile picture(String name) {
		return picture(name, files);
	}

	private PackFile picture(String name, Map<String, PackFile> files) {
		PackFile file = find(name, files);
		if (file.kind() != Kind.PICTURE) throw new IllegalArgumentException(name + " isn't a picture.");
		return file;
	}

	/** The one in the size of the text, or as big as it is. */
	String icon(String name, boolean big) {
		return letters(textPicture(name), big ? PackWriter.BIG_ICON : PackWriter.ICON);
	}

	/** What goes in front of the title of a menu, so that the picture is behind all of it. */
	String background(String name) {
		PackFile picture = textPicture(name);
		if (picture.height() < MENU_TITLE) {
			throw new IllegalArgumentException(name + " is " + picture.size() + ", and that's too small for behind a menu. A menu is 176 pixels wide.");
		}
		return letters(picture, PackWriter.TO_CORNER, PackWriter.BACKGROUND, PackWriter.TO_TITLE);
	}

	private PackFile textPicture(String name) {
		PackFile picture = picture(name);
		if (picture.fitsInText()) return picture;
		throw new IllegalArgumentException(name + " is " + picture.size() + ", and that's too big. It can be "
				+ PackWriter.LARGEST_ICON + " x " + PackWriter.LARGEST_ICON + " at most.");
	}

	private static String letters(PackFile picture, char... letters) {
		return "<!shadow><white><font:'" + Marks.NAMESPACE + ":" + picture.key() + "'>" + new String(letters) + "</font></white></!shadow>";
	}

	/** What an item has to look like for this picture or 3D model. */
	NamespacedKey model(String name, Material item) {
		NamespacedKey elsewhere = elsewhere(name);
		if (elsewhere != null) return elsewhere;
		PackFile file = find(name);
		return key(switch (file.kind()) {
			case MODEL -> "model/";
			case PROJECT -> "whole/";
			case PICTURE -> TOOLS.matcher(item.name()).matches() ? "held/" : "flat/";
			case SOUND -> throw new IllegalArgumentException(name + " isn't a picture.");
		} + file.key());
	}

	/** What stands in the world. A project of Blockbench has bones and animations, and everything else is one piece. */
	Blueprint blueprint(String name) {
		NamespacedKey elsewhere = elsewhere(name);
		if (elsewhere != null) return Blueprint.of(name, elsewhere);
		Blueprint known = known(name);
		if (known != null) return known;
		PackFile file = find(name);
		if (file.kind() != Kind.PROJECT) return Blueprint.of(name, model(name, Material.PAPER));
		return Blockbench.read(file, picture -> pictureOf(picture, files), sound -> soundOf(sound, files)).blueprint().withoutCubes();
	}

	/** The one that players have. Null when it isn't in the resource pack, and when it's no project of Blockbench. */
	Blueprint known(String name) {
		return blueprints.get(name.replace('\\', '/'));
	}

	/** The picture itself, for what's behind a tab with advancements. */
	NamespacedKey texture(String name) {
		NamespacedKey elsewhere = elsewhere(name);
		return elsewhere != null ? elsewhere : key("item/" + picture(name).key());
	}

	/** What a player looks like who wears something with this picture. */
	NamespacedKey armor(String name) {
		NamespacedKey elsewhere = elsewhere(name);
		if (elsewhere != null) return elsewhere;
		PackFile picture = picture(name);
		if (!picture.isArmor()) {
			throw new IllegalArgumentException(name + " is " + picture.size() + ". What players wear needs a picture of 64 x 32 pixels, or"
					+ " 128 x 64 and so on, painted like Minecraft's own armor.");
		}
		return key(picture.key());
	}

	NamespacedKey sound(String name) {
		NamespacedKey elsewhere = elsewhere(name);
		if (elsewhere != null) return elsewhere;
		PackFile file = find(name);
		if (file.kind() != Kind.SOUND) throw new IllegalArgumentException(name + " isn't a sound. Minecraft plays OGG files.");
		return key(file.key());
	}

	private static NamespacedKey key(String name) {
		return new NamespacedKey(Marks.NAMESPACE, name);
	}

	/** Says so when a block can't have this picture or 3D model. */
	void checkForBlock(String name) {
		if (elsewhere(name) == null && find(name).kind() == Kind.SOUND) throw new IllegalArgumentException(name + " isn't a picture.");
	}

	/** In a whole resource pack, and in the ones of other plugins, things have names like "mypack:ruby". Null for the name of a file. */
	static NamespacedKey elsewhere(String name) {
		if (!name.contains(":")) return null;
		NamespacedKey key = NamespacedKey.fromString(name);
		if (key == null) throw new IllegalArgumentException("Nothing in a resource pack can be called \"" + name + "\". It looks like mypack:ruby, with small letters.");
		return key;
	}
}
