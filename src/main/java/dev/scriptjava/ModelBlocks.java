package dev.scriptjava;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Marker;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BlockVector;

/**
 * The own blocks that look like others to the server, so the chunk remembers which ones they are.
 *
 * <p>Some have a 3D model. No block of Minecraft can look like that, so there's an invisible one in the world, and what players see
 * is an item in the same place. The item isn't saved with the world: so there are never two of them, and when something takes it
 * away, it comes back. All others are normal blocks that are something special, and need nothing more.
 */
final class ModelBlocks {
	/**
	 * @param front where the side looks to that's the north in Blockbench
	 * @param isSolid whether players bump into it
	 * @param normal null for a 3D model. For a normal block, it's the item that players place
	 */
	record Model(String name, BlockFace front, boolean isSolid, Material normal) {
		private static final String SOFT = "soft";

		Model(String name, Material normal) {
			this(name, BlockFace.NORTH, true, normal);
		}

		/** Like "chair north", "fern north soft" or "fast_hopper north hopper". */
		static Model of(String text) {
			String[] words = text.split(" ");
			String more = words.length < 3 ? "" : words[2];
			return new Model(words[0], BlockFace.valueOf(words[1].toUpperCase(Locale.ROOT)), !more.equals(SOFT),
					more.isEmpty() || more.equals(SOFT) ? null : Material.getMaterial(more.toUpperCase(Locale.ROOT)));
		}

		/** What the server thinks that a 3D model is. */
		Material type() {
			return isSolid ? Material.BARRIER : Material.STRUCTURE_VOID;
		}

		/** A torch on a wall and a cauldron with water are other types, but someone placed them with the same item. */
		boolean is(BlockData block) {
			return normal == null ? block.getMaterial() == type() : block.getPlacementMaterial() == normal;
		}

		boolean isAt(Block block) {
			return normal == null ? block.getType() == type() : is(block.getBlockData());
		}

		@Override
		public String toString() {
			String more = normal != null ? " " + normal.name().toLowerCase(Locale.ROOT) : isSolid ? "" : " " + SOFT;
			return name + " " + front.name().toLowerCase(Locale.ROOT) + more;
		}
	}

	/** One in a loaded part of a world. */
	private static final class Shown {
		private final Model model;
		/** Null when it isn't there yet. */
		private ItemDisplay display;

		private Shown(Model model) {
			this.model = model;
		}

		private void hide() {
			if (display != null) display.remove();
			display = null;
		}
	}

	private static final String KEY = "model";
	private static final NamespacedKey MARKER = new NamespacedKey(Marks.NAMESPACE, "model");
	/** So often it looks whether the normal ones are still there. Players don't see a difference, so there's no hurry. */
	private static final int LOOK_TICKS = 20;

	private final Platform platform;
	/** Finds the block with a name, or null when no script has it now. */
	private final Function<String, ScriptBlock> named;
	private final Map<Block, Shown> all = new HashMap<>();
	/** From new parts of worlds. Each one says which block is there. */
	private final List<Marker> markers = new ArrayList<>();
	private int ticks;

	ModelBlocks(Platform platform, Function<String, ScriptBlock> named) {
		this.platform = platform;
		this.named = named;
	}

	/** Whether one with a 3D model can be there. */
	static boolean isInvisible(Material type) {
		return type == Material.BARRIER || type == Material.STRUCTURE_VOID;
	}

	private static NamespacedKey key(int x, int y, int z) {
		return PlaceKeys.of(KEY, x, y, z);
	}

	private static PersistentDataContainer data(Block block) {
		return block.getChunk().getPersistentDataContainer();
	}

	/** Goes through the ones that a chunk or a file remembers. */
	static void forEach(PersistentDataContainer data, BiConsumer<BlockVector, Model> code) {
		PlaceKeys.forEach(data, KEY, (place, key) -> code.accept(place, Model.of(data.get(key, PersistentDataType.STRING))));
	}

	/** When a part of a world is loaded. */
	void read(Chunk chunk) {
		forEach(chunk.getPersistentDataContainer(), (place, model) -> all.putIfAbsent(blockAt(chunk, place), new Shown(model)));
	}

	/** Goes through the ones in a part of a world, with their names. */
	void in(Chunk chunk, BiConsumer<Block, String> code) {
		forEach(chunk.getPersistentDataContainer(), (place, model) -> {
			Block block = blockAt(chunk, place);
			if (model.isAt(block)) code.accept(block, model.name);
		});
	}

	/** When a part of a world goes away. The server can keep what's in there for a while, and then there would be two of them. */
	void leave(Chunk chunk) {
		forEach(chunk.getPersistentDataContainer(), (place, _) -> leave(blockAt(chunk, place)));
	}

	private void leave(Block block) {
		Shown shown = all.remove(block);
		if (shown != null) shown.hide();
	}

	/** When a whole world goes away. The server doesn't say anything about its parts then. */
	void leave(World world) {
		all.keySet().stream().filter(block -> block.getWorld().equals(world)).toList().forEach(this::leave);
		markers.removeIf(marker -> marker.getWorld().equals(world));
	}

	private static Block blockAt(Chunk chunk, BlockVector place) {
		return chunk.getWorld().getBlockAt(place.getBlockX(), place.getBlockY(), place.getBlockZ());
	}

	/**
	 * Puts one into a part of a world that's still being made. Its chunk can't remember it yet, so an invisible marker does that until
	 * it's loaded.
	 */
	static void put(LimitedRegion region, int x, int y, int z, Model model) {
		// A normal one is there already, with everything in it.
		if (model.normal == null) region.setType(x, y, z, model.type());
		region.spawn(new Location(region.getWorld(), x + 0.5, y + 0.5, z + 0.5), Marker.class, marker ->
				marker.getPersistentDataContainer().set(MARKER, PersistentDataType.STRING, model.toString()));
	}

	/** Looks at everything that comes into a world. */
	void read(Entity entity) {
		if (entity instanceof Marker marker && marker.getPersistentDataContainer().has(MARKER)) markers.add(marker);
	}

	private void replace(Marker marker) {
		// When it's gone again with its part of the world, it also comes back with it.
		if (!marker.isValid()) return;
		Block block = marker.getLocation().getBlock();
		Model model = Model.of(marker.getPersistentDataContainer().get(MARKER, PersistentDataType.STRING));
		if (model.isAt(block)) put(block, model);
		marker.remove();
	}

	/** Whether there's one in the loaded parts of the worlds. */
	boolean hasAny() {
		return !all.isEmpty();
	}

	/** The name of the own block in this place, or null when there's none. */
	String at(Block block) {
		Shown shown = all.get(block);
		return shown == null || !shown.model.isAt(block) ? null : shown.model.name;
	}

	/** Whether there was one until this moment. */
	boolean wasAt(BlockState before) {
		Shown shown = all.get(before.getBlock());
		return shown != null && shown.model.is(before.getBlockData());
	}

	/** Whether a normal one would turn into this. Then nobody knows any more that it was special. */
	boolean isLost(Block block, BlockData now) {
		Shown shown = all.get(block);
		return shown != null && shown.model.normal != null && shown.model.isAt(block) && !shown.model.is(now);
	}

	/** Where the front of the 3D model in this place looks to, or null when there's none. */
	BlockFace frontAt(Block block) {
		Shown shown = all.get(block);
		return shown == null || shown.model.normal != null ? null : shown.model.front;
	}

	/** Says which own block the next one in this place is. */
	void put(Block block, Model model) {
		forget(block);
		all.put(block, new Shown(model));
		data(block).set(key(block.getX(), block.getY(), block.getZ()), PersistentDataType.STRING, model.toString());
	}

	void forget(Block block) {
		Shown before = all.remove(block);
		if (before == null) return;
		before.hide();
		data(block).remove(key(block.getX(), block.getY(), block.getZ()));
	}

	/** Shows the ones that players can't see yet, and takes away what's left of others. */
	void check() {
		List<Marker> found = List.copyOf(markers);
		markers.clear();
		found.forEach(this::replace);
		boolean isTime = ++ticks % LOOK_TICKS == 0;
		all.entrySet().stream().filter(each -> each.getValue().model.normal == null ? !isFine(each.getKey(), each.getValue()) : isTime)
				.map(Map.Entry::getKey).toList().forEach(this::check);
	}

	private boolean isFine(Block block, Shown shown) {
		return shown.display != null && shown.display.isValid() && shown.model.isAt(block);
	}

	/** Looks again at the ones with this name, because a script can say something else about them now. */
	void check(String name) {
		all.entrySet().stream().filter(each -> each.getValue().model.name.equals(name)).map(Map.Entry::getKey).toList().forEach(this::check);
	}

	/** Right after something changed there. */
	void check(Block block) {
		Shown shown = all.get(block);
		if (shown == null) return;
		Location place = block.getLocation();
		if (!platform.isLoaded(place)) {
			leave(block);
			return;
		}
		if (!shown.model.isAt(block)) {
			forget(block);
			return;
		}
		// Whatever its script says now: there can be something inside, so it stays what it is.
		if (shown.model.normal != null) return;
		ScriptBlock own = named.apply(shown.model.name);
		if (own != null && !own.look().isModel()) {
			// It has pictures now, or it's a normal block.
			platform.blocks().put(own, block, shown.model.front);
			return;
		}
		if (own != null && own.isSolid != shown.model.isSolid) {
			Model model = new Model(own.name, shown.model.front, own.isSolid, null);
			BlockVariables.keep(block, () -> block.setType(model.type()));
			put(block, model);
			shown = all.get(block);
		}
		if (!isFine(block, shown)) {
			Location middle = place.toCenterLocation().setDirection(shown.model.front.getDirection());
			String name = shown.model.name;
			shown.display = platform.spawn(middle, ItemDisplay.class, display -> {
				display.setPersistent(false);
				display.setItemStack(ScriptBlock.item(platform, name, name));
			});
		}
	}

	/** When the plugin stops, because the server can go on without it. */
	void hideAll() {
		all.values().forEach(Shown::hide);
	}

	private List<Block> in(Location corner, BlockVector size) {
		return all.keySet().stream().filter(block -> block.getWorld().equals(corner.getWorld())
				&& isIn(block.getX() - corner.getBlockX(), size.getBlockX())
				&& isIn(block.getY() - corner.getBlockY(), size.getBlockY())
				&& isIn(block.getZ() - corner.getBlockZ(), size.getBlockZ())).toList();
	}

	private static boolean isIn(int place, int size) {
		return place >= 0 && place < size;
	}

	/** Writes the ones in a box into the file with its blocks. The corner is the one with the lowest numbers. */
	void save(PersistentDataContainer file, Location corner, BlockVector size) {
		for (Block block : in(corner, size)) {
			Model model = all.get(block).model;
			if (model.isAt(block)) {
				file.set(key(block.getX() - corner.getBlockX(), block.getY() - corner.getBlockY(), block.getZ() - corner.getBlockZ()),
						PersistentDataType.STRING, model.toString());
			}
		}
	}

	/** Before other blocks come into a box. */
	void forget(Location corner, BlockVector size) {
		in(corner, size).forEach(this::forget);
	}

	/** Takes them out of such a file, when its blocks are in the world. */
	void restore(PersistentDataContainer file, Location corner) {
		forEach(file, (place, model) -> {
			Block block = corner.getBlock().getRelative(place.getBlockX(), place.getBlockY(), place.getBlockZ());
			// The server leaves structure void out of its files.
			if (model.normal == null) block.setType(model.type());
			put(block, model);
			check(block);
		});
	}
}
