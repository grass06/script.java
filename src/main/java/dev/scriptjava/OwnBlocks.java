package dev.scriptjava;

import com.destroystokyo.paper.event.block.AnvilDamagedEvent;
import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import dev.scriptjava.BlockKinds.Known;
import dev.scriptjava.ModelBlocks.Model;
import io.papermc.paper.event.block.BlockBreakBlockEvent;
import io.papermc.paper.event.block.PlayerShearBlockEvent;
import io.papermc.paper.event.player.PlayerFlowerPotManipulateEvent;
import io.papermc.paper.event.player.PlayerPickBlockEvent;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.stream.Stream;
import org.bukkit.Chunk;
import org.bukkit.ExplosionResult;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.RegionAccessor;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BellRingEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockCookEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockIgniteEvent.IgniteCause;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.CauldronLevelChangeEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.block.MoistureChangeEvent;
import org.bukkit.event.block.NotePlayEvent;
import org.bukkit.event.block.SculkBloomEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.block.SpongeAbsorbEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.BrewEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.structure.Structure;
import org.bukkit.util.BlockVector;

/**
 * The blocks of all scripts. The server thinks that they're mushroom blocks, so everything that's different about them is here: how
 * someone places one, how long it takes to break it, and what falls out.
 */
final class OwnBlocks {
	/** What needs a real server. */
	interface Game {
		/** @param kind like "minecraft:mushroom_stem[down=true,...]" */
		BlockData data(String kind);

		/**
		 * A normal block.
		 *
		 * @param front where that one looks to. To the north, a hopper still goes down
		 */
		BlockData data(Material block, BlockFace front);

		/** Mushroom blocks close their sides when there's another one next to them. Stops that, because it would make other kinds of them. */
		void keepKinds() throws ReflectiveOperationException;

		boolean isBlock(Material material);

		/** Whether it's only one block, and everything in it falls out when someone breaks it. */
		boolean isSimple(Material block);

		/** Gives a block what a player's item would give it: a name, and the skin of a head. */
		void dress(RegionAccessor where, int x, int y, int z, ItemStack item);

		/** Whether someone with their feet at this height stands on it. */
		boolean isTop(Block block, double height);

		/** What a player looks at and is close enough to break, or null. */
		Block target(Player player);

		/** How fast a player breaks a block with what they hold, compared to other blocks. 0 is never, and infinity right away. */
		double breakSpeed(Player player, Material block);

		/** Lets a player break blocks this many times as fast as usual, until the next call. */
		void changeSpeed(Player player, double times);

		/** Whether something falls out when a player breaks it with what they hold. */
		boolean hasRightTool(Player player, Material block);

		boolean hasSilkTouch(Player player);

		/** The level of Fortune, 0 for none. */
		int fortune(Player player);

		/** Whether something happens when a player clicks on this side of it, like with a chest. */
		boolean reacts(Player player, Block clicked, BlockFace side);

		/** Whether a new block takes its place, like with grass. */
		boolean isReplaceable(Block block);

		/**
		 * Lets a player place a block when there's room for it, and no plugin says no.
		 *
		 * @param item what they hold
		 */
		boolean place(Player player, Block place, Block against, BlockData block, ItemStack item, EquipmentSlot hand);

		/** Plays the sound of a block of Minecraft, for one that's new or broken. */
		void playSound(Block at, Material like, boolean isNew);

		void drop(Block at, ItemStack item);

		/** Puts everything into a chest that it only gets when someone opens it. */
		void fill(Block block);

		/**
		 * Lets these things fall out of a block that someone broke, and not what Minecraft has for it. What was in it stays, and what
		 * fell off its sides.
		 */
		void changeDrops(BlockDropItemEvent event, List<ItemStack> drops);

		float blastResistance(Material block);

		boolean canBePushed(Material block);

		/** Shows pieces of a block with a 3D model that breaks. */
		void crumble(Block at, ItemStack item);

		/** Lets a player hold this item after a click with the middle mouse button. */
		void pick(PlayerPickBlockEvent event, ItemStack item);

		/** Goes through the blocks in a part of a world that are one of these kinds. */
		void find(Chunk chunk, Set<String> kinds, BiConsumer<Block, String> code);

		/** Whether something happens there, like in a furnace. That's only near players. */
		boolean isAwake(Block block);

		boolean letsLightThrough(Block block);
	}

	/** One in a file of {@link Area#save}. */
	interface Saved {
		/**
		 * Puts it into a part of a world that's still being made.
		 *
		 * @param turns how often its building is turned to the right
		 */
		void put(LimitedRegion region, int x, int y, int z, int turns);
	}

	/** What falls out of a block. */
	private record Loot(Block block, List<ItemStack> items) {}

	/** In the order of the kinds of a block. */
	static final List<BlockFace> FRONTS = List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST);
	/** How strong a TNT is. */
	private static final float TNT = 4;
	private static final List<BlockFace> SIDES = List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN);
	/** Paper forgets what it was told when someone reloads its settings. */
	private static final int REMIND_TICKS = 20;
	/** A player's game tries both hands within this time, in milliseconds. */
	private static final long SAME_CLICK = 100;

	/** The ones of this server, because scripts can also ask for one in static methods. */
	static volatile OwnBlocks current;

	final Marks<ScriptBlock> all = new Marks<>("block");
	/** The ones with a 3D model, and normal ones that are something special. */
	final ModelBlocks models;
	/** The ones that do something by themselves. */
	final PlacedBlocks placed;
	final BlockLights lights;
	private final Platform platform;
	private final BlockKinds kinds;
	private final Game game;
	private final Listener listener = new Listener() {};
	/** Makes the resource pack again. */
	private Runnable whenNew = () -> {};
	private boolean isTelling;
	private boolean isStarted;
	private boolean hasSteps;
	private boolean isBroken;
	/** When players did something with their first hand. */
	private final Map<Player, Long> lastClicks = new HashMap<>();
	/** Which blocks players stand on. */
	private final Map<Player, Block> standing = new HashMap<>();
	/** What explodes now, and how strong it is. */
	private UUID exploding;
	private float power;
	/** Of the one that someone breaks in this moment, or null. */
	private Loot loot;

	OwnBlocks(Platform platform, BlockKinds kinds, Game game) {
		this.platform = platform;
		this.kinds = kinds;
		this.game = game;
		models = new ModelBlocks(platform, all::named);
		placed = new PlacedBlocks(platform, this, game);
		lights = new BlockLights(platform, this, game);
	}

	/** When the server starts: the blocks in the worlds are there before any script is. */
	void read() {
		kinds.read();
		// Without its script, nobody knows any more what falls out of it.
		listen(BlockPlaceEvent.class, EventPriority.LOWEST, event -> {
			if (isWaiting(event.getItemInHand())) event.setCancelled(true);
		});
		if (!known().isEmpty() || kinds.isBroken()) start();
		// The file knows nothing about normal blocks that are something special. Only the worlds do.
		platform.loadedChunks().forEach(this::startFor);
		if (!isStarted) listen(ChunkLoadEvent.class, EventPriority.LOWEST, event -> startFor(event.getChunk()));
	}

	/** They also need someone who looks after them when their script has a mistake. */
	private void startFor(Chunk chunk) {
		if (isStarted) return;
		models.read(chunk);
		if (models.hasAny()) start();
	}

	/** When the plugin stops. */
	void close() {
		models.hideAll();
	}

	/** Also the ones that no script has now. */
	Collection<Known> known() {
		return kinds.all();
	}

	/** Says how many more there can be. */
	String room() {
		List<String> old = known().stream().filter(block -> !block.kinds().isEmpty() && all.named(block.name()) == null).map(Known::name).toList();
		return "There's room for " + kinds.left() + " more, and for as many as you like with a 3D model."
				+ (old.isEmpty() ? "" : " No script has " + Plural.list(old, "or") + " any more, but the worlds still know " + (old.size() == 1 ? "it" : "them")
				+ ". To make room, stop the server and delete " + (old.size() == 1 ? "it" : "them") + " in " + BlockKinds.PLACE + ".");
	}

	/** Runs the code when one is new or looks different. */
	void whenNew(Runnable code) {
		whenNew = code;
	}

	void add(ScriptBlock block) {
		all.add(block.script, block.name, block);
		if (!isStarted) start();
	}

	boolean isBlock(Material material) {
		return game.isBlock(material);
	}

	/** Why a normal block can't be something special, or null when it can. */
	String problem(Material block) {
		if (!game.isBlock(block)) return "Material." + block + " isn't a block. Take an item that's one, like a chest, or make it with customItem.";
		return game.isSimple(block) ? null : "Material." + block + " can't be something special, because it's more than one block or keeps what's inside."
				+ " Take one that isn't a bed, a door, a high plant or a shulker box.";
	}

	/** Finds a place for all blocks of a script among those of Minecraft. */
	void save(ScriptRuntime script) {
		all.of(script).forEach(block -> {
			kinds(block);
			models.check(block.name);
		});
		placed.lookAgain();
	}

	/** The first one looks to the north, and the next ones to the east, the south and the west. */
	private synchronized List<String> kinds(ScriptBlock block) {
		if (block.kinds != null) return block.kinds;
		boolean isNew;
		try {
			isNew = kinds.put(block.name, block.look());
		} catch (IllegalStateException e) {
			throw block.mistake(e.getMessage());
		}
		block.kinds = kinds.get(block.name).kinds();
		if (isNew && !isTelling) {
			isTelling = true;
			platform.runLater(1, () -> {
				isTelling = false;
				whenNew.run();
			});
		}
		return block.kinds;
	}

	BlockData data(ScriptBlock block, BlockFace front) {
		if (block.isRemembered()) {
			throw new IllegalStateException("The block '" + block.name + "' " + block.more() + ", and that's more than block data. Put it somewhere with place(block).");
		}
		return real(block, front);
	}

	/** What it is for the server. For some, that isn't all of it. */
	private BlockData real(ScriptBlock block, BlockFace front) {
		int turn = FRONTS.indexOf(front);
		if (turn < 0) throw new IllegalArgumentException("The front can only look to the NORTH, EAST, SOUTH or WEST, not " + front + ".");
		if (block.isNormal()) return game.data(block.normal, front);
		List<String> kinds = kinds(block);
		if (block.look().isModel()) return game.data("minecraft:" + model(block, front).type().name().toLowerCase(Locale.ROOT));
		return game.data(kinds.get(block.look().front() == null ? 0 : turn));
	}

	private static Model model(ScriptBlock block, BlockFace front) {
		return block.isNormal() ? new Model(block.name, block.normal) : new Model(block.name, front, block.isSolid, null);
	}

	/** Turns a block of a world into an own one. */
	void put(ScriptBlock block, Block place, BlockFace front) {
		BlockData data = real(block, front);
		Known before = knownAt(place);
		if (before == null || !before.name().equals(block.name)) BlockVariables.forget(place);
		if (block.isRemembered()) models.put(place, model(block, front));
		BlockVariables.keep(place, () -> place.setBlockData(data));
		if (block.isNormal()) dress(block, place);
		models.check(place);
		placed.add(place, block);
	}

	private void dress(ScriptBlock block, Block place) {
		game.dress(place.getWorld(), place.getX(), place.getY(), place.getZ(), block.item());
	}

	/**
	 * When a block has a 3D model now, the ones that are still in the world as mushroom blocks get it too. The same for a normal one.
	 *
	 * @return which one of the scripts it is, or null
	 */
	ScriptBlock renew(Block block, String kind) {
		Known known = kinds.at(kind);
		ScriptBlock own = running(known);
		if (own != null && own.isRemembered()) put(own, block, FRONTS.get(known.kinds().indexOf(kind)));
		return own;
	}

	/** Like the other one, in a part of the world that's still being made. The place there is how many blocks away from the spot it is. */
	void put(ScriptBlock block, Spot spot, int x, int y, int z, BlockFace front) {
		spot.set(x, y, z, real(block, front));
		if (block.isNormal()) game.dress(spot.region(), spot.x() + x, spot.y() + y, spot.z() + z, block.item());
		if (block.isRemembered()) ModelBlocks.put(spot.region(), spot.x() + x, spot.y() + y, spot.z() + z, model(block, front));
	}

	/**
	 * The ones in a file with blocks. When a building is turned around, the server also turns the open and closed sides of mushroom
	 * blocks, and that makes other blocks of them. So they have to be put there again after that.
	 */
	Map<BlockVector, Saved> in(Structure file) {
		Map<BlockVector, Saved> found = new HashMap<>();
		file.getPalettes().stream().limit(1).flatMap(palette -> palette.getBlocks().stream()).forEach(block -> {
			if (!isMushroom(block.getType())) return;
			String kind = block.getBlockData().getAsString();
			Known known = kinds.at(kind);
			if (known == null) return;
			List<String> all = known.kinds();
			found.put(new BlockVector(block.getX(), block.getY(), block.getZ()), (region, x, y, z, turns) ->
					region.setBlockData(x, y, z, game.data(all.get((all.indexOf(kind) + turns) % all.size()))));
		});
		ModelBlocks.forEach(file.getPersistentDataContainer(), (place, model) -> found.put(place, (region, x, y, z, turns) -> {
			BlockFace front = FRONTS.get((FRONTS.indexOf(model.front()) + turns) % FRONTS.size());
			ModelBlocks.put(region, x, y, z, new Model(model.name(), front, model.isSolid(), model.normal()));
		}));
		return found;
	}

	static boolean isMushroom(Material type) {
		return type == Material.RED_MUSHROOM_BLOCK || type == Material.BROWN_MUSHROOM_BLOCK || type == Material.MUSHROOM_STEM;
	}

	/** Also when no script has it now. Null for a normal block that's nothing special. */
	Known knownAt(Block block) {
		Known kind = isMushroom(block.getType()) ? kinds.at(block.getBlockData().getAsString()) : null;
		if (kind != null) return kind;
		String name = models.at(block);
		if (name == null) return null;
		Known known = kinds.get(name);
		// The file doesn't know the normal ones, and someone can have deleted it.
		return known != null ? known : new Known(name, List.of(), null);
	}

	/** Null when no script has it now, or when it's null. */
	ScriptBlock running(Known known) {
		return known == null ? null : all.named(known.name());
	}

	/** Null when it's a normal block, or one that no script has now. */
	ScriptBlock at(Block block) {
		return running(knownAt(block));
	}

	/** @param item may be null. The answer is null when it's normal */
	ScriptBlock of(ItemStack item) {
		return item == null ? null : all.of(item.getPersistentDataContainer());
	}

	private void start() {
		isStarted = true;
		keepKinds();
		platform.runTimer(REMIND_TICKS, REMIND_TICKS, this::keepKinds);
		platform.runTimer(1, 1, () -> platform.players().forEach(player -> changeSpeed(player, game.target(player))));
		platform.loadedChunks().forEach(models::read);
		platform.runTimer(1, 1, models::check);
		platform.runTimer(1, 1, placed::tick);
		listen(ChunkLoadEvent.class, EventPriority.LOWEST, event -> {
			models.read(event.getChunk());
			placed.look(event.getChunk());
		});
		listen(ChunkUnloadEvent.class, EventPriority.MONITOR, event -> models.leave(event.getChunk()));
		listen(WorldUnloadEvent.class, EventPriority.MONITOR, event -> {
			if (!event.isCancelled()) models.leave(event.getWorld());
		});
		listen(EntityAddToWorldEvent.class, EventPriority.LOWEST, event -> models.read(event.getEntity()));
		// Late, so that other scripts and plugins can say no first.
		listen(PlayerInteractEvent.class, EventPriority.HIGH, this::click);
		listen(BlockPlaceEvent.class, EventPriority.HIGH, this::placed);
		listen(BlockPlaceEvent.class, EventPriority.LOWEST, event -> {
			if (isTakingPlace(event)) event.setCancelled(true);
			else remember(event);
		});
		listen(BlockPlaceEvent.class, EventPriority.MONITOR, this::placedNormal);
		listen(PlayerBucketEmptyEvent.class, EventPriority.LOWEST, event -> {
			// All others wash it away, and then it falls out.
			if (event.getBucket() == Material.POWDER_SNOW_BUCKET && isSoft(event.getBlock())) event.setCancelled(true);
		});
		listen(EntityChangeBlockEvent.class, EventPriority.MONITOR, event -> {
			if (event.isCancelled() || !(event.getEntity() instanceof FallingBlock) || !isSoft(event.getBlock())) return;
			ScriptBlock block = at(event.getBlock());
			if (block != null) drop(event.getBlock(), block);
		});
		// Sand falls down, and an enderman takes something away. But a special block stays what it is.
		listen(EntityChangeBlockEvent.class, EventPriority.HIGH, event -> {
			if (isWaiting(event.getBlock()) || models.isLost(event.getBlock(), event.getBlockData())) event.setCancelled(true);
		});
		// The same when copper gets old, ice melts or grass grows over dirt.
		for (Class<? extends BlockGrowEvent> type : List.of(BlockGrowEvent.class, BlockFormEvent.class, BlockSpreadEvent.class)) {
			listen(type, EventPriority.HIGH, event -> {
				if (models.isLost(event.getBlock(), event.getNewState().getBlockData())) event.setCancelled(true);
			});
		}
		listen(BlockFadeEvent.class, EventPriority.HIGH, event -> {
			if (models.isLost(event.getBlock(), event.getNewState().getBlockData())) event.setCancelled(true);
		});
		// A special sponge doesn't soak up water, because then it would be a wet sponge, which is another block.
		listen(SpongeAbsorbEvent.class, EventPriority.HIGH, event -> {
			if (models.at(event.getBlock()) != null) event.setCancelled(true);
		});
		// Fire doesn't burn a special block away, so it stays what it is, like copper that doesn't get old.
		listen(BlockBurnEvent.class, EventPriority.HIGH, event -> {
			if (models.at(event.getBlock()) != null) event.setCancelled(true);
		});
		// A special one made of leaves doesn't rot away when no log is near it.
		listen(LeavesDecayEvent.class, EventPriority.HIGH, event -> {
			if (models.at(event.getBlock()) != null) event.setCancelled(true);
		});
		listen(AnvilDamagedEvent.class, EventPriority.HIGH, event -> {
			Location place = event.getInventory().getLocation();
			if (place != null && models.at(place.getBlock()) != null) event.setCancelled(true);
		});
		// Water washes some of them away, like heads.
		listen(BlockBreakBlockEvent.class, EventPriority.LOWEST, event -> {
			Known known = knownAt(event.getBlock());
			if (known == null) return;
			event.getDrops().clear();
			ScriptBlock block = running(known);
			if (block != null) event.getDrops().addAll(drops(block, 0));
		});
		// A giant mushroom takes the place of other mushroom blocks. What it grows out of goes away.
		listen(StructureGrowEvent.class, EventPriority.HIGH, event -> {
			Material sapling = event.getLocation().getBlock().getType();
			event.getBlocks().removeIf(state -> knownAt(state.getBlock()) != null && state.getBlock().getType() != sapling);
		});
		listen(BlockIgniteEvent.class, EventPriority.HIGH, event -> {
			if (event.getCause() == IgniteCause.LAVA && !canBurn(event.getBlock())) event.setCancelled(true);
		});
		listen(BlockDamageEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = at(event.getBlock());
			if (block != null && block.punched != null) block.run(() -> block.punched.run(event.getPlayer(), event.getBlock(), event));
			// Nobody can dig a barrier, and everyone breaks structure void at once.
			ScriptBlock model = ModelBlocks.isInvisible(event.getBlock().getType()) ? at(event.getBlock()) : null;
			if (model == null) return;
			if (game.breakSpeed(event.getPlayer(), model.like) > 0) event.setInstaBreak(true);
			else event.setCancelled(true);
		});
		listen(BlockBreakEvent.class, EventPriority.LOWEST, this::startBreaking);
		listen(BlockBreakEvent.class, EventPriority.HIGH, this::breaking);
		listen(BlockBreakEvent.class, EventPriority.MONITOR, this::broken);
		listen(TNTPrimeEvent.class, EventPriority.HIGH, this::primed);
		listen(ProjectileHitEvent.class, EventPriority.HIGH, event -> {
			Block there = event.getHitBlock();
			ScriptBlock block = there == null || event.isCancelled() ? null : at(there);
			if (block != null && block.hit != null) block.run(() -> block.hit.run(there, event.getEntity()));
		});
		listen(BlockRedstoneEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = at(event.getBlock());
			if (block != null && block.powered != null) block.run(() -> block.powered.run(event.getBlock(), event));
		});
		listen(NotePlayEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
			if (block != null && block.played != null) block.run(() -> block.played.run(event.getBlock(), event));
		});
		listen(BlockDispenseEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
			if (block != null && block.dispensed != null) block.run(() -> block.dispensed.run(event.getBlock(), event));
		});
		listen(BlockFertilizeEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() || event.getPlayer() == null ? null : at(event.getBlock());
			if (block != null && block.fed != null) block.run(() -> block.fed.run(event.getPlayer(), event.getBlock(), event));
		});
		listen(PlayerShearBlockEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
			if (block != null && block.sheared != null) block.run(() -> block.sheared.run(event.getPlayer(), event.getBlock(), event));
		});
		listen(BlockCookEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
			if (block != null && block.cooked != null) block.run(() -> block.cooked.run(event.getBlock(), event));
		});
		listen(BellRingEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
			if (block != null && block.rung != null) block.run(() -> block.rung.run(event.getBlock(), event));
		});
		listen(SignChangeEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
			if (block != null && block.wrote != null) block.run(() -> block.wrote.run(event.getPlayer(), event.getBlock(), event));
		});
		listen(BrewEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
			if (block != null && block.brewed != null) block.run(() -> block.brewed.run(event.getBlock(), event));
		});
		listen(MoistureChangeEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
			if (block != null && block.moistened != null) block.run(() -> block.moistened.run(event.getBlock(), event));
		});
		listen(CauldronLevelChangeEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
			if (block != null && block.cauldronChanged != null) block.run(() -> block.cauldronChanged.run(event.getBlock(), event));
		});
		listen(PlayerFlowerPotManipulateEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() ? null : at(event.getFlowerpot());
			if (block != null && block.potted != null) block.run(() -> block.potted.run(event.getPlayer(), event.getFlowerpot(), event));
		});
		listen(SculkBloomEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
			if (block != null && block.bloomed != null) block.run(() -> block.bloomed.run(event.getBlock(), event));
		});
		// Early, because some scripts and plugins put everything right into the inventory then.
		listen(BlockDropItemEvent.class, EventPriority.LOWEST, event -> {
			if (loot != null && loot.block.equals(event.getBlock())) game.changeDrops(event, loot.items);
			loot = null;
		});
		listen(BlockDestroyEvent.class, EventPriority.MONITOR, this::destroyed);
		listen(ExplosionPrimeEvent.class, EventPriority.MONITOR, event -> {
			exploding = event.getEntity().getUniqueId();
			power = event.getRadius();
		});
		listen(EntityExplodeEvent.class, EventPriority.MONITOR, event -> {
			if (event.isCancelled()) return;
			Entity entity = event.getEntity();
			// A TNT explodes a bit above its feet.
			Location middle = event.getLocation().clone().add(0, entity instanceof TNTPrimed ? 0.06 : 0, 0);
			float strength = entity.getUniqueId().equals(exploding) ? power : power(event.getExplosionResult(), event.getYield());
			explode(middle, strength, event.blockList(), event.getYield(), event.getExplosionResult());
		});
		listen(BlockExplodeEvent.class, EventPriority.MONITOR, event -> {
			if (event.isCancelled()) return;
			Location middle = event.getBlock().getLocation().toCenterLocation();
			explode(middle, power(event.getExplosionResult(), event.getYield()), event.blockList(), event.getYield(), event.getExplosionResult());
		});
		listen(BlockPistonExtendEvent.class, EventPriority.HIGH, event -> {
			if (isStuck(event.getBlocks())) event.setCancelled(true);
		});
		listen(BlockPistonRetractEvent.class, EventPriority.HIGH, event -> {
			if (isStuck(event.getBlocks())) event.setCancelled(true);
		});
		listen(PlayerPickBlockEvent.class, EventPriority.HIGH, event -> {
			ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
			if (block != null) game.pick(event, block.item());
		});
		listen(PrepareItemCraftEvent.class, EventPriority.HIGH, event -> {
			if (!Marks.isOurs(event.getRecipe()) && hasOne(Stream.of(event.getInventory().getMatrix()))) event.getInventory().setResult(null);
		});
		listen(CrafterCraftEvent.class, EventPriority.HIGH, event -> {
			if (!Marks.isOurs(event.getRecipe()) && hasOne(Marks.items(event))) event.setCancelled(true);
		});
		listen(PlayerQuitEvent.class, EventPriority.MONITOR, event -> {
			lastClicks.remove(event.getPlayer());
			standing.remove(event.getPlayer());
		});
	}

	private <E extends Event> void listen(Class<E> type, EventPriority priority, Consumer<? super E> code) {
		platform.listen(listener, type, priority, code);
	}

	private void keepKinds() {
		if (isBroken) return;
		try {
			game.keepKinds();
		} catch (ReflectiveOperationException | LinkageError e) {
			isBroken = true;
			platform.log(Level.WARNING, "The blocks of scripts can turn into others on this server, because it doesn't let script.java change one of its settings (" + e
					+ "). Do it yourself: set disable-mushroom-block-updates to true in config/paper-global.yml, and restart the server.", null);
		}
	}

	/** @param block what the player looks at, or null */
	private void changeSpeed(Player player, Block block) {
		Known known = block == null || player.getGameMode() == GameMode.CREATIVE || ModelBlocks.isInvisible(block.getType()) ? null : knownAt(block);
		ScriptBlock own = running(known);
		// When a script has a mistake, its blocks have to wait for it.
		game.changeSpeed(player, known == null ? 1 : own == null ? 0 : speed(player, block.getType(), own.like));
	}

	/** How many times as fast as usual a player breaks something when it's like another block. */
	private double speed(Player player, Material type, Material like) {
		double usual = game.breakSpeed(player, type);
		// What breaks at once or never always does that.
		return type == like || usual == 0 || Double.isInfinite(usual) ? 1 : game.breakSpeed(player, like) / usual;
	}

	private void click(PlayerInteractEvent event) {
		Player player = event.getPlayer();
		Block clicked = event.getClickedBlock();
		// Right after this, the server works out how long it takes.
		if (event.getAction() == Action.LEFT_CLICK_BLOCK) changeSpeed(player, clicked);
		// Like in Clicks: for the second half of a click, the server says that it's not for the block.
		if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.useInteractedBlock() == Event.Result.DENY) return;
		Long last = lastClicks.get(player);
		if (event.getHand() == EquipmentSlot.OFF_HAND && last != null && platform.currentMillis() - last < SAME_CLICK) {
			// The player's game doesn't know that the first hand did something.
			event.setCancelled(true);
			return;
		}
		boolean hasSomething = !isEmpty(player.getInventory().getItemInMainHand()) || !isEmpty(player.getInventory().getItemInOffHand());
		boolean isForBlock = !player.isSneaking() || !hasSomething;
		ScriptBlock block = at(clicked);
		if (isForBlock && block != null && block.click != null) {
			used(player, event);
			block.run(() -> block.click.run(player, clicked, event));
			// That can take a while, and the other half of the click only comes now.
			lastClicks.computeIfPresent(player, (_, _) -> platform.currentMillis());
			return;
		}
		ScriptBlock item = of(event.getItem());
		// The server places the normal ones. An item from the time when they had pictures isn't a block.
		if (item == null || item.isNormal() && game.isBlock(event.getItem().getType())) return;
		if (event.useItemInHand() == Event.Result.DENY || isForBlock && game.reacts(player, clicked, event.getBlockFace())) return;
		used(player, event);
		place(player, item, clicked, event);
	}

	private void used(Player player, PlayerInteractEvent event) {
		event.setCancelled(true);
		lastClicks.put(player, platform.currentMillis());
	}

	private static boolean isEmpty(ItemStack item) {
		return item == null || item.isEmpty();
	}

	private void place(Player player, ScriptBlock block, Block clicked, PlayerInteractEvent event) {
		Block place = game.isReplaceable(clicked) && knownAt(clicked) == null ? clicked : clicked.getRelative(event.getBlockFace());
		if (knownAt(place) != null) return;
		ItemStack item = event.getItem();
		BlockFace front = player.getFacing().getOppositeFace();
		BlockData data = real(block, front);
		// Before anyone hears about the new block, so that they know which one it is.
		if (block.isRemembered()) models.put(place, model(block, front));
		boolean isPlaced = game.place(player, place, clicked, data, item, event.getHand());
		if (isPlaced) models.check(place);
		else models.forget(place);
		if (!isPlaced) return;
		if (block.isNormal()) dress(block, place);
		// Its code can have made another one of it.
		ScriptBlock now = at(place);
		if (now != null) placed.add(place, now);
		game.playSound(place, block.like, true);
		player.swingHand(event.getHand());
		if (player.getGameMode() != GameMode.CREATIVE) item.subtract();
	}

	/** The server places the normal ones. This is before the code of scripts, so that it knows which one it is. */
	private void remember(BlockPlaceEvent event) {
		Block place = event.getBlockPlaced();
		ItemStack item = event.getItemInHand();
		ScriptBlock block = of(item);
		if (block == null) {
			models.forget(place);
			return;
		}
		if (!block.isNormal()) return;
		// When its script says something else now, an old item is still what it was.
		Model model = new Model(block.name, item.getType());
		// Some plugins only want to know whether someone could build there.
		if (!model.isAt(place)) return;
		// Two slabs can be in one place. Then nobody would know which one is special.
		if (before(event).anyMatch(state -> model.is(state.getBlockData()))) event.setCancelled(true);
		else models.put(place, model);
	}

	private void placedNormal(BlockPlaceEvent event) {
		ScriptBlock item = of(event.getItemInHand());
		// It was there before, so it stays.
		if (item == null || !item.isNormal() || isTakingPlace(event)) return;
		Block place = event.getBlockPlaced();
		if (event.isCancelled() || !event.canBuild()) {
			models.forget(place);
			return;
		}
		// Its code can have made another one of it.
		ScriptBlock now = at(place);
		if (now != null) placed.add(place, now);
	}

	private void placed(BlockPlaceEvent event) {
		ScriptBlock block = event.isCancelled() ? null : at(event.getBlockPlaced());
		if (block != null && block.placed != null) block.run(() -> block.placed.run(event.getPlayer(), event.getBlockPlaced(), event));
	}

	private void startBreaking(BlockBreakEvent event) {
		Known known = knownAt(event.getBlock());
		if (known == null) return;
		Player player = event.getPlayer();
		ScriptBlock block = running(known);
		if (block == null) {
			if (player.getGameMode() != GameMode.CREATIVE) event.setCancelled(true);
			return;
		}
		boolean hasXp = block.mostXp > 0 && hasDrops(player, block) && !game.hasSilkTouch(player);
		// A spawner would always give some, and someone could put it there again and again.
		event.setExpToDrop(hasXp ? Script.random(block.leastXp, block.mostXp) : 0);
	}

	private boolean hasDrops(Player player, ScriptBlock block) {
		return player.getGameMode() != GameMode.CREATIVE && game.hasRightTool(player, block.like);
	}

	private void breaking(BlockBreakEvent event) {
		ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
		if (block == null) return;
		if (block.unbreakable) {
			event.setCancelled(true);
			return;
		}
		if (block.broken != null) block.run(() -> block.broken.run(event.getPlayer(), event.getBlock(), event));
	}

	/** A special TNT is about to go off. The block is still there, so the script can do its own thing. */
	private void primed(TNTPrimeEvent event) {
		ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
		if (block != null && block.primed != null) block.run(() -> block.primed.run(event.getBlock(), event));
	}

	/** What falls out only comes with the next event. When there's none, another plugin just wanted to know whether someone can break it. */
	private void broken(BlockBreakEvent event) {
		loot = null;
		ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
		if (block == null) return;
		if (block.isNormal()) game.fill(event.getBlock());
		loot = new Loot(event.getBlock(), hasDrops(event.getPlayer(), block) ? drops(event.getPlayer(), block) : List.of());
		leaves(event.getBlock(), block);
		game.playSound(event.getBlock(), block.like, false);
		if (block.look().isModel()) game.crumble(event.getBlock(), block.item());
	}

	/** Its light goes at once, and the next normal block there is nothing special. Everything else can wait. */
	private void leaves(Block place, ScriptBlock block) {
		if (block.light > 0) platform.runLater(1, () -> placed.check(place));
		if (block.isNormal()) platform.runLater(1, () -> models.check(place));
	}

	/** With what this player holds. */
	private List<ItemStack> drops(Player player, ScriptBlock block) {
		if (game.hasSilkTouch(player) && block.drops != null && !block.drops.isEmpty()) return List.of(block.item());
		return drops(block, block.like.name().endsWith("_ORE") ? game.fortune(player) : 0);
	}

	/** @param fortune works like for the ores of Minecraft */
	private static List<ItemStack> drops(ScriptBlock block, int fortune) {
		if (block.drops == null) return List.of(block.item());
		return block.drops.stream().map(item -> item.asQuantity(item.getAmount() * Math.max(1, Script.random(0, fortune + 1)))).toList();
	}

	private void drop(Block at, ScriptBlock block) {
		drops(block, 0).forEach(item -> game.drop(at, item));
	}

	/** By something else than a player, like a wither or a command. */
	private void destroyed(BlockDestroyEvent event) {
		Known known = event.isCancelled() ? null : knownAt(event.getBlock());
		if (known == null) return;
		ScriptBlock block = running(known);
		if (block != null) leaves(event.getBlock(), block);
		if (!event.willDrop()) return;
		event.setWillDrop(false);
		if (block != null) drop(event.getBlock(), block);
	}

	/** The events don't say how strong it is, but when things get lost, that's one in so many. */
	private static float power(ExplosionResult result, float yield) {
		return result == ExplosionResult.DESTROY_WITH_DECAY && yield > 0 ? 1 / yield : TNT;
	}

	private void explode(Location middle, float power, List<Block> blocks, float yield, ExplosionResult result) {
		if (result != ExplosionResult.DESTROY && result != ExplosionResult.DESTROY_WITH_DECAY) return;
		List<Block> own = blocks.stream().filter(block -> knownAt(block) != null).toList();
		if (own.isEmpty()) return;
		Blast blast = new Blast(middle, power, blocks, this::cost);
		blocks.removeIf(block -> own.contains(block) || !blast.breaks(block));
		for (Block block : own) {
			if (!blast.breaks(block)) continue;
			ScriptBlock is = at(block);
			if (is != null && is.exploded != null) is.run(() -> is.exploded.run(block));
			block.setType(Material.AIR);
			placed.check(block);
			models.check(block);
			BlockVariables.forget(block);
			if (Math.random() < yield) drop(block, is);
		}
	}

	private Blast.Cost cost(Block block) {
		if (block.isEmpty()) return Blast.Cost.AIR;
		Material type = block.getType();
		float server = game.blastResistance(type);
		Known known = knownAt(block);
		if (known == null) return Blast.Cost.of(server, server);
		ScriptBlock own = running(known);
		// One without its script waits for it, a blastproof one never breaks, and one with a 3D model is as hard as the server thinks.
		return Blast.Cost.of(server, own == null || own.blastproof ? Float.MAX_VALUE : ModelBlocks.isInvisible(type) ? server : game.blastResistance(own.like));
	}

	/** Whether it's an own block, but its script isn't there. */
	private boolean isWaiting(Block block) {
		Known known = knownAt(block);
		return known != null && running(known) == null;
	}

	private boolean isWaiting(ItemStack item) {
		return item != null && all.isMarked(item.getPersistentDataContainer()) && of(item) == null;
	}

	private boolean isSoft(Block block) {
		return block.getType() == Material.STRUCTURE_VOID && models.at(block) != null;
	}

	/** The server thinks that structure void is like grass, and a slab can have another one on top. */
	boolean isTakingPlace(BlockPlaceEvent event) {
		return before(event).anyMatch(models::wasAt);
	}

	/** What was there. A bed needs two places. */
	private static Stream<BlockState> before(BlockPlaceEvent event) {
		return event instanceof BlockMultiPlaceEvent more ? more.getReplacedBlockStates().stream() : Stream.ofNullable(event.getBlockReplacedState());
	}

	/** For lava, all mushroom blocks are like wood. */
	private boolean canBurn(Block fire) {
		boolean hasOwn = false;
		for (BlockFace side : SIDES) {
			Block next = fire.getRelative(side);
			if (!next.getType().isFlammable()) continue;
			ScriptBlock own = at(next);
			if (knownAt(next) == null || own != null && own.like.isFlammable()) return true;
			hasOwn = true;
		}
		return !hasOwn;
	}

	private boolean isStuck(List<Block> pushed) {
		return pushed.stream().anyMatch(block -> {
			// It would break structure void, and the world only remembers where they are now.
			if (models.at(block) != null) return true;
			ScriptBlock own = at(block);
			return own == null ? isWaiting(block) : own.light > 0 || !game.canBePushed(own.like);
		});
	}

	private boolean hasOne(Stream<ItemStack> items) {
		return items.anyMatch(item -> item != null && all.isMarked(item.getPersistentDataContainer()));
	}

	/** Only when a block needs it, because players move all the time. */
	void listenToSteps() {
		if (hasSteps) return;
		hasSteps = true;
		listen(PlayerMoveEvent.class, EventPriority.MONITOR, this::move);
	}

	private void move(PlayerMoveEvent event) {
		if (event.isCancelled()) return;
		Player player = event.getPlayer();
		Block below = player.getGameMode() == GameMode.SPECTATOR ? null : below(event.getTo());
		if (below == null) {
			standing.remove(player);
			return;
		}
		if (below.equals(standing.put(player, below))) return;
		ScriptBlock block = at(below);
		if (block != null && block.step != null) block.run(() -> block.step.run(player, below));
	}

	/** What someone stands on, or null when there's nothing. */
	private Block below(Location feet) {
		Block in = feet.getBlock();
		boolean isWhole = feet.getY() == feet.getBlockY();
		// Most blocks are as high as a whole one. But a slab isn't, and with a pressure plate, the feet are in the same place.
		if (models.at(in) != null && (isWhole || game.isTop(in, feet.getY()))) return in;
		return isWhole ? in.getRelative(BlockFace.DOWN) : null;
	}
}
