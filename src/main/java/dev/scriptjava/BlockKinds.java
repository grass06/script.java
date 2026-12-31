package dev.scriptjava;

import dev.scriptjava.internal.PlainData;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * Which blocks of Minecraft the own blocks of scripts really are. The game can't have new ones, but the blocks of giant mushrooms
 * come in 64 kinds each, one for every way in which their sides can be open or closed, and nothing ever makes some of those. The
 * file blocks.yml remembers who has which kind, because that's all that a world knows about them.
 */
final class BlockKinds {
	/**
	 * The names of its pictures. All but the side can be null, and then it's like another one. A 3D model is always alone.
	 *
	 * @param isTurned whether each one in the world is turned another way
	 */
	record Look(String side, String top, String bottom, String front, boolean isTurned) {
		private static final Set<String> MODELS = Set.of("json", "bbmodel");

		Look(String side, String top, String bottom, String front) {
			this(side, top, bottom, front, false);
		}

		static boolean isModel(String name) {
			return name != null && MODELS.contains(PackFolder.ending(name));
		}

		boolean isModel() {
			return isModel(side);
		}

		/** How many kinds it needs. When it has a front, it can look in four directions, and a 3D model is no mushroom block. */
		int turns() {
			return isModel() ? 0 : front == null ? 1 : 4;
		}
	}

	/** @param kinds the first one looks to the north, and the next ones to the east, the south and the west. None for a 3D model */
	record Known(String name, List<String> kinds, Look look) {}

	/** All kinds that own blocks can use. The last ones only come when someone builds with mushroom blocks. */
	static final List<String> FREE = free();
	static final String PLACE = "plugins/script.java/blocks.yml";
	private static final String HEADER = """
			# The own blocks of scripts. Minecraft can't have new blocks, so each one is a kind of giant mushroom block that nothing else uses,
			# or a barrier when it has a 3D model.
			# The worlds only know the kinds, so keep this file with them. Without it, nobody knows any more which block is which.
			# To make room, stop the server and delete the blocks here that nobody needs any more.
			""";

	private final Path file;
	/** Other threads need them for the resource pack, so there's always a new map when something changes. */
	private volatile Map<String, Known> known = Map.of();
	private volatile Map<String, Known> byKind = Map.of();
	/** Why the file can't be used, or null. */
	private String problem;

	BlockKinds(Path file) {
		this.file = file;
	}

	private static List<String> free() {
		List<String> kinds = new ArrayList<>();
		// First the ones that builders never saw: they're at the bottom of something big.
		for (String sides : new String[] {"d dn de ds dw dne des dsw dnw", "dns dew dnes desw dnsw dnew", "udns udew udnes udesw udnsw udnew"}) {
			for (String block : new String[] {"red_mushroom_block", "brown_mushroom_block", "mushroom_stem"}) add(kinds, block, sides);
		}
		add(kinds, "red_mushroom_block", "udn ude uds udw udne udes udsw udnw dnesw");
		add(kinds, "brown_mushroom_block", "dnesw");
		add(kinds, "mushroom_stem", "ud udn ude uds udw udne udes udsw udnw");
		return List.copyOf(kinds);
	}

	/** @param closed the first letters of the sides that are closed, for one kind after the other */
	private static void add(List<String> kinds, String block, String closed) {
		for (String sides : closed.split(" ")) {
			kinds.add(Stream.of("down", "east", "north", "south", "up", "west").map(side -> side + "=" + sides.contains(side.substring(0, 1)))
					.collect(Collectors.joining(",", "minecraft:" + block + "[", "]")));
		}
	}

	/** Only when the server starts. After that, nobody else changes the file. */
	void read() {
		if (Files.notExists(file)) return;
		Map<String, Known> read = new LinkedHashMap<>();
		try {
			List<String> left = new ArrayList<>(FREE);
			String text = Files.readString(file);
			if (text.isBlank()) {
				// Nobody writes it like that. It can happen when the power goes out.
				problem = PLACE + " is empty, but it has to say which block in your worlds is which. Put one from a backup there, and restart the server."
						+ " Only delete it when you have no backup, because then your blocks can turn into each other.";
				return;
			}
			PlainData.fromYaml(text).forEach((name, about) -> {
				if (!(about instanceof Map<?, ?> parts) || !(parts.get("kinds") instanceof List<?> written)) return;
				List<String> kinds = written.stream().map(String::valueOf).filter(left::remove).toList();
				Look look = look(parts.get("pictures"), Boolean.TRUE.equals(parts.get("turned")));
				if (!kinds.isEmpty() || look.isModel()) read.put(String.valueOf(name), new Known(String.valueOf(name), kinds, look));
			});
		} catch (IOException | YAMLException e) {
			problem = PLACE + " can't be read (" + Variables.reason(e) + "). It says which block in your worlds is which, so repair it, and restart the server.";
			return;
		}
		use(read);
	}

	private static Look look(Object pictures, boolean isTurned) {
		Map<?, ?> names = pictures instanceof Map<?, ?> map ? map : Map.of();
		return new Look(text(names.get("side")), text(names.get("top")), text(names.get("bottom")), text(names.get("front")), isTurned);
	}

	private static String text(Object name) {
		return name == null ? null : name.toString();
	}

	private void use(Map<String, Known> all) {
		Map<String, Known> kinds = new HashMap<>();
		all.values().forEach(block -> block.kinds.forEach(kind -> kinds.put(kind, block)));
		known = all;
		byKind = kinds;
	}

	/** Null when no script ever had a block with this name. */
	Known get(String name) {
		return known.get(name);
	}

	/** Which one a kind stands for, like "minecraft:red_mushroom_block[down=true,...]", or null. */
	Known at(String kind) {
		// Then it's one of someone, but nobody knows of whom.
		if (problem != null && FREE.contains(kind)) return new Known("?", List.of(kind), null);
		return byKind.get(kind);
	}

	/** Whether nobody knows which block is which until someone repairs the file. */
	boolean isBroken() {
		return problem != null;
	}

	/** Also the ones that no script has any more, because they can still be in a world. */
	Collection<Known> all() {
		return known.values();
	}

	/** How many kinds nobody has yet. */
	int left() {
		return FREE.size() - byKind.size();
	}

	/**
	 * Remembers a block. A new one gets a kind that's still free.
	 *
	 * @return whether something about it is new
	 * @throws IllegalStateException when there's none any more, or when the file can't be used
	 */
	boolean put(String name, Look look) {
		if (problem != null) throw new IllegalStateException(problem);
		Known before = known.get(name);
		List<String> kinds = new ArrayList<>(before == null ? List.of() : before.kinds);
		FREE.stream().filter(kind -> !byKind.containsKey(kind)).limit(Math.max(0, look.turns() - kinds.size())).forEach(kinds::add);
		if (kinds.size() < look.turns()) {
			throw new IllegalStateException("There's no room for the block '" + name + "'. Minecraft has " + FREE.size() + " kinds that own blocks can use,"
					+ " and one with a front needs 4. All of them are taken in " + PLACE + ". Stop the server and delete the ones there that nobody needs any more.");
		}
		Known now = new Known(name, List.copyOf(kinds), look);
		if (now.equals(before)) return false;
		Map<String, Known> all = new LinkedHashMap<>(known);
		all.put(name, now);
		try {
			write(all);
		} catch (IOException e) {
			// It would be another block after the next restart.
			throw new IllegalStateException("Can't write " + PLACE + ", so there can't be new blocks: " + e.getMessage(), e);
		}
		use(all);
		return true;
	}

	/** Like with the variables, a crash can't leave half a file. */
	private void write(Map<String, Known> all) throws IOException {
		Map<String, Object> written = new LinkedHashMap<>();
		all.forEach((name, block) -> {
			Map<String, Object> pictures = new LinkedHashMap<>();
			pictures.put("side", block.look.side);
			pictures.put("top", block.look.top);
			pictures.put("bottom", block.look.bottom);
			pictures.put("front", block.look.front);
			pictures.values().removeIf(picture -> picture == null);
			Map<String, Object> parts = new LinkedHashMap<>();
			parts.put("kinds", block.kinds);
			parts.put("pictures", pictures);
			if (block.look.isTurned) parts.put("turned", true);
			written.put(name, parts);
		});
		Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
		// Without DSYNC, it can still be empty when the power goes out right after this.
		Files.writeString(temporary, HEADER + PlainData.toYaml(written), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
				StandardOpenOption.WRITE, StandardOpenOption.DSYNC);
		try {
			Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
		}
	}
}
