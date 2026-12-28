package dev.scriptjava;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import dev.scriptjava.BlockKinds.Known;
import dev.scriptjava.ModelBlocks.Model;
import io.papermc.paper.event.player.PlayerPickBlockEvent;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.stream.Stream;
import org.bukkit.ExplosionResult;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.structure.Structure;
import org.bukkit.util.BlockVector;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * The blocks of all scripts. The server thinks that they're mushroom blocks, so everything that's different about them is here: how
 * someone places one, how long it takes to break it, and what falls out.
 */
final class OwnBlocks {
	/** What needs a real server. */
	interface Game {
		/** @param kind like "minecraft:mushroom_stem[down=true,...]" */
		BlockData data(String kind);

		/** Mushroom blocks close their sides when there's another one next to them. Stops that, because it would make other kinds of them. */
		void keepKinds() throws ReflectiveOperationException;

		boolean isBlock(Material material);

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
		 * Lets a player place a block, when there's room for it and no plugin says no.
		 *
		 * @param item what they hold
		 */
		boolean place(Player player, Block place, Block against, BlockData block, ItemStack item, EquipmentSlot hand);

		/** Plays the sound of a block of Minecraft, for one that's new or broken. */
		void playSound(Block at, Material like, boolean isNew);

		void drop(Block at, ItemStack item);

		float blastResistance(Material block);

		boolean canBePushed(Material block);

		/** Shows pieces of a block with a 3D model that breaks. */
		void crumble(Block at, ItemStack item);

		/** Lets a player hold this item after a click with the middle mouse button. */
		void pick(PlayerPickBlockEvent event, ItemStack item);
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

	/** In the order of the kinds of a block. */
	static final List<BlockFace> FRONTS = List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST);
	/** No explosion of Minecraft breaks a block with more than this. Obsidian has 1200, and stone 6. */
	private static final float TOUGH = 100;
	/** Paper forgets what it was told when someone reloads its settings. */
	private static final int REMIND_TICKS = 20;
	/** A player's game tries both hands within this time, in milliseconds. */
	private static final long SAME_CLICK = 100;

	/** The ones of this server, because scripts can also ask for one in static methods. */
	static volatile OwnBlocks current;

	final Marks<ScriptBlock> all = new Marks<>("block");
	/** The ones with a 3D model. */
	final ModelBlocks models;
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

	OwnBlocks(Platform platform, BlockKinds kinds, Game game) {
		this.platform = platform;
		this.kinds = kinds;
		this.game = game;
		models = new ModelBlocks(platform, all::named);
	}

	/** When the server starts: the blocks in the worlds are there before any script is. */
	void read() {
		kinds.read();
		if (!known().isEmpty()) start();
	}

	/** When the plugin stops. */
	void close() {
		models.hideAll();
	}

	/** Also the ones that no script has now. */
	Collection<Known> known() {
		return kinds.all();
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

	/** Finds a place for all blocks of a script among those of Minecraft. */
	void save(ScriptRuntime script) {
		all.of(script).forEach(block -> {
			kinds(block);
			models.check(block.name);
		});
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
		if (block.look().isModel()) {
			throw new IllegalStateException("The block '" + block.name + "' has a 3D model, and that's more than block data. Put it somewhere with place(block).");
		}
		return real(block, front);
	}

	/** What it is for the server. With a 3D model, that isn't all of it. */
	private BlockData real(ScriptBlock block, BlockFace front) {
		int turn = FRONTS.indexOf(front);
		if (turn < 0) throw new IllegalArgumentException("The front can only look to the NORTH, EAST, SOUTH or WEST, not " + front + ".");
		List<String> kinds = kinds(block);
		if (block.look().isModel()) return game.data("minecraft:" + model(block, front).type().name().toLowerCase(Locale.ROOT));
		return game.data(kinds.get(block.look().front() == null ? 0 : turn));
	}

	private static Model model(ScriptBlock block, BlockFace front) {
		return new Model(block.name, front, block.isSolid);
	}

	/** Turns a block of a world into an own one. */
	void put(ScriptBlock block, Block place, BlockFace front) {
		BlockData data = real(block, front);
		if (block.look().isModel()) models.put(place, model(block, front));
		place.setBlockData(data);
		models.check(place);
	}

	/** Like the other one, in a part of a world that's still being made. The place there is how many blocks away from the spot it is. */
	void put(ScriptBlock block, Spot spot, int x, int y, int z, BlockFace front) {
		spot.set(x, y, z, real(block, front));
		if (block.look().isModel()) ModelBlocks.put(spot.region(), spot.x() + x, spot.y() + y, spot.z() + z, model(block, front));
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
			ModelBlocks.put(region, x, y, z, new Model(model.name(), front, model.isSolid()));
		}));
		return found;
	}

	private static boolean isMushroom(Material type) {
		return type == Material.RED_MUSHROOM_BLOCK || type == Material.BROWN_MUSHROOM_BLOCK || type == Material.MUSHROOM_STEM;
	}

	private Known knownAt(Block block) {
		Material type = block.getType();
		return ModelBlocks.isInvisible(type) ? knownModel(models.at(block)) : isMushroom(type) ? kinds.at(block.getBlockData().getAsString()) : null;
	}

	private Known knownModel(String name) {
		if (name == null) return null;
		Known known = kinds.get(name);
		// Someone can have deleted the file that knows it.
		return known != null ? known : new Known(name, List.of(), null);
	}

	private ScriptBlock running(Known known) {
		return known == null ? null : all.named(known.name());
	}

	/** Null when it's a normal block, or one that no script has now. */
	ScriptBlock at(Block block) {
		return running(knownAt(block));
	}

	/** @param item may be null. The answer is null when it's a normal one */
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
		listen(ChunkLoadEvent.class, EventPriority.LOWEST, event -> models.read(event.getChunk()));
		listen(ChunkUnloadEvent.class, EventPriority.MONITOR, event -> models.leave(event.getChunk()));
		listen(EntityAddToWorldEvent.class, EventPriority.LOWEST, event -> models.read(event.getEntity()));
		// Late, so that other scripts and plugins can say no first.
		listen(PlayerInteractEvent.class, EventPriority.HIGH, this::click);
		listen(BlockPlaceEvent.class, EventPriority.HIGH, this::placed);
		listen(BlockPlaceEvent.class, EventPriority.LOWEST, event -> {
			// The server thinks that structure void is like grass.
			if (event.getBlockReplacedState().getType() == Material.STRUCTURE_VOID && models.at(event.getBlock()) != null) event.setCancelled(true);
		});
		listen(BlockDamageEvent.class, EventPriority.HIGH, event -> {
			// Nobody can dig a barrier, and everyone breaks structure void at once.
			ScriptBlock model = ModelBlocks.isInvisible(event.getBlock().getType()) ? at(event.getBlock()) : null;
			if (model == null) return;
			if (game.breakSpeed(event.getPlayer(), model.like) > 0) event.setInstaBreak(true);
			else event.setCancelled(true);
		});
		listen(BlockBreakEvent.class, EventPriority.LOWEST, this::startBreaking);
		listen(BlockBreakEvent.class, EventPriority.HIGH, this::breaking);
		listen(BlockBreakEvent.class, EventPriority.HIGHEST, this::broken);
		listen(BlockDestroyEvent.class, EventPriority.HIGHEST, this::destroyed);
		listen(EntityExplodeEvent.class, EventPriority.HIGHEST, event -> {
			if (!event.isCancelled()) explode(event.getLocation(), event.blockList(), event.getYield(), event.getExplosionResult());
		});
		listen(BlockExplodeEvent.class, EventPriority.HIGHEST, event -> {
			if (!event.isCancelled()) explode(event.getBlock().getLocation().toCenterLocation(), event.blockList(), event.getYield(), event.getExplosionResult());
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
		game.changeSpeed(player, known == null ? 1 : own == null ? 0 : game.breakSpeed(player, own.like) / game.breakSpeed(player, block.getType()));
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
			return;
		}
		ScriptBlock item = of(event.getItem());
		if (item == null || event.useItemInHand() == Event.Result.DENY || isForBlock && game.reacts(player, clicked, event.getBlockFace())) return;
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
		if (block.look().isModel()) models.put(place, model(block, front));
		boolean isPlaced = game.place(player, place, clicked, data, item, event.getHand());
		if (isPlaced) models.check(place);
		else models.forget(place);
		if (!isPlaced) return;
		game.playSound(place, block.like, true);
		player.swingHand(event.getHand());
		if (player.getGameMode() != GameMode.CREATIVE) item.subtract();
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
		} else if (block.mostXp > 0 && hasDrops(player, block) && !game.hasSilkTouch(player)) {
			event.setExpToDrop(Script.random(block.leastXp, block.mostXp));
		}
	}

	private boolean hasDrops(Player player, ScriptBlock block) {
		return player.getGameMode() != GameMode.CREATIVE && game.hasRightTool(player, block.like);
	}

	private void breaking(BlockBreakEvent event) {
		ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
		if (block != null && block.broken != null) block.run(() -> block.broken.run(event.getPlayer(), event.getBlock(), event));
	}

	private void broken(BlockBreakEvent event) {
		ScriptBlock block = event.isCancelled() ? null : at(event.getBlock());
		if (block == null) return;
		Player player = event.getPlayer();
		boolean dropsThings = event.isDropItems() && hasDrops(player, block);
		// There would be mushrooms.
		event.setDropItems(false);
		game.playSound(event.getBlock(), block.like, false);
		if (block.look().isModel()) game.crumble(event.getBlock(), block.item());
		if (!dropsThings) return;
		if (game.hasSilkTouch(player) && block.drops != null && !block.drops.isEmpty()) game.drop(event.getBlock(), block.item());
		else drop(event.getBlock(), block, block.like.name().endsWith("_ORE") ? game.fortune(player) : 0);
	}

	/** @param fortune works like for the ores of Minecraft */
	private void drop(Block at, ScriptBlock block, int fortune) {
		if (block.drops == null) {
			game.drop(at, block.item());
			return;
		}
		for (ItemStack item : block.drops) {
			ItemStack dropped = item.clone();
			dropped.setAmount(item.getAmount() * Math.max(1, Script.random(0, fortune + 1)));
			game.drop(at, dropped);
		}
	}

	/** By something else than a player, like a wither or a command. */
	private void destroyed(BlockDestroyEvent event) {
		ScriptBlock block = event.isCancelled() || !event.willDrop() ? null : at(event.getBlock());
		if (block == null) return;
		event.setWillDrop(false);
		drop(event.getBlock(), block, 0);
	}

	/** The server would let it break all of them, because mushroom blocks are soft. */
	private void explode(Location middle, List<Block> blocks, float yield, ExplosionResult result) {
		if (result != ExplosionResult.DESTROY && result != ExplosionResult.DESTROY_WITH_DECAY) return;
		List<Block> own = blocks.stream().filter(block -> knownAt(block) != null).toList();
		List<Block> tough = own.stream().filter(this::isTough).toList();
		blocks.removeIf(block -> own.contains(block) || isBehind(tough, block, middle));
		for (Block block : own) {
			if (tough.contains(block) || isBehind(tough, block, middle)) continue;
			ScriptBlock is = at(block);
			block.setType(Material.AIR);
			BlockVariables.forget(block);
			if (Math.random() < yield) drop(block, is, 0);
		}
	}

	private boolean isTough(Block block) {
		ScriptBlock own = at(block);
		return own == null || game.blastResistance(own.like) > TOUGH;
	}

	private static boolean isBehind(List<Block> tough, Block block, Location middle) {
		if (tough.isEmpty()) return false;
		Vector start = middle.toVector();
		Vector way = new Vector(block.getX() + 0.5, block.getY() + 0.5, block.getZ() + 0.5).subtract(start);
		double distance = way.length();
		return distance > 0 && tough.stream().anyMatch(wall -> BoundingBox.of(wall).rayTrace(start, way, distance) != null);
	}

	private boolean isStuck(List<Block> pushed) {
		return pushed.stream().anyMatch(block -> {
			// A piston would break structure void.
			if (ModelBlocks.isInvisible(block.getType())) return models.at(block) != null;
			ScriptBlock own = at(block);
			return own != null && !game.canBePushed(own.like);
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
		Location to = event.getTo();
		// These blocks are as high as a whole one. When the feet are somewhere in between, there's something else below them.
		if (to.getY() != to.getBlockY() || player.getGameMode() == GameMode.SPECTATOR) {
			standing.remove(player);
			return;
		}
		Block below = to.getBlock().getRelative(BlockFace.DOWN);
		if (below.equals(standing.put(player, below))) return;
		ScriptBlock block = at(below);
		if (block != null && block.step != null) block.run(() -> block.step.run(player, below));
	}
}
