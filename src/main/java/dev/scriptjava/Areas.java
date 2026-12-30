package dev.scriptjava;

import io.papermc.paper.event.player.PlayerFlowerPotManipulateEvent;
import io.papermc.paper.event.player.PlayerOpenSignEvent;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;

/** Looks who goes in and out of the areas of one script, and keeps the protected ones as they are. */
final class Areas {
	/** What's different in some of them. */
	enum Rule {
		NO_DAMAGE, NO_FALL_DAMAGE, NO_PVP, NO_VOID, NO_HUNGER, NO_TARGETS, NO_MONSTERS, NO_MOBS
	}

	/** Then a mob comes without anyone wanting it. For all others, someone did something, or there was a mob already. */
	private static final Set<SpawnReason> BY_THEMSELVES = EnumSet.of(SpawnReason.NATURAL, SpawnReason.JOCKEY, SpawnReason.MOUNT, SpawnReason.SPAWNER,
			SpawnReason.TRIAL_SPAWNER, SpawnReason.VILLAGE_DEFENSE, SpawnReason.VILLAGE_INVASION, SpawnReason.REINFORCEMENTS, SpawnReason.NETHER_PORTAL,
			SpawnReason.SILVERFISH_BLOCK, SpawnReason.TRAP, SpawnReason.ENDER_PEARL, SpawnReason.RAID, SpawnReason.PATROL);

	private final ScriptRuntime script;
	private final Platform platform;
	private final List<Area> watched = new ArrayList<>();
	private final List<Area> guarded = new ArrayList<>();
	private final Map<Rule, List<Area>> ruled = new EnumMap<>(Rule.class);
	/** The events that these rules listen to already. */
	private final Set<Class<?>> heard = new HashSet<>();
	/** The ones that not everyone can go in. */
	private final List<Area> restricted = new ArrayList<>();
	/** Where players were when they were still in the right place. */
	private final Map<Player, Location> lastPlaces = new HashMap<>();
	/** The ones that get another biome. */
	final SlowWork biomes;
	private boolean watches;
	private boolean guards;

	Areas(ScriptRuntime script, Platform platform) {
		this.script = script;
		this.platform = platform;
		biomes = new SlowWork(script, "biome");
	}

	void watch(Area area) {
		if (!watched.contains(area)) watched.add(area);
		if (watches) return;
		watches = true;
		// Every tick, because someone who runs is through a finish line in two.
		script.every("areas", 1, _ -> look());
		script.onQuit(player -> {
			List.copyOf(watched).forEach(each -> each.left(player));
			lastPlaces.remove(player);
		});
	}

	void restrict(Area area) {
		if (!restricted.contains(area)) restricted.add(area);
		watch(area);
	}

	void forget(Area area) {
		for (List<Area> areas : List.of(watched, guarded, restricted)) areas.remove(area);
		ruled.values().forEach(areas -> areas.remove(area));
	}

	/** The ones that do something by themselves. */
	int count() {
		return (int) Stream.concat(Stream.of(watched, guarded), ruled.values().stream()).flatMap(List::stream).distinct().count();
	}

	private void look() {
		List<Area> areas = List.copyOf(watched);
		// Where the camera of a cutscene goes doesn't count.
		List<Player> players = platform.players().stream().filter(player -> !Cutscene.isIn(player)).toList();
		if (!restricted.isEmpty()) players.forEach(this::sendBack);
		for (Area area : areas) players.forEach(area::rescue);
		// Out goes first, so that what the next area does to a player stays.
		for (Area area : areas) players.forEach(area::lookWhoLeft);
		for (Area area : areas) players.forEach(area::lookWhoEntered);
	}

	/** Whoever is somewhere they can't be goes back to where they were before. */
	private void sendBack(Player player) {
		Location here = player.getLocation();
		Area wrong = refusing(player, here);
		if (wrong == null) {
			lastPlaces.put(player, here);
			return;
		}
		Location spawn = player.getWorld().getSpawnLocation();
		for (Location back : List.of(lastPlaces.getOrDefault(player, spawn), spawn)) {
			if (refusing(player, back) != null) continue;
			back.setYaw(here.getYaw());
			back.setPitch(here.getPitch());
			player.teleport(back);
			if (!wrong.refusal().isEmpty()) Script.actionBar(player, wrong.refusal());
			return;
		}
	}

	/** The area that this player can't be in, or null when it's a good place. */
	private Area refusing(Player player, Location place) {
		return restricted.stream().filter(area -> area.refuses(player, place)).findFirst().orElse(null);
	}

	void add(Area area, Rule... rules) {
		for (Rule rule : rules) {
			List<Area> areas = ruled.computeIfAbsent(rule, _ -> new ArrayList<>());
			if (!areas.contains(area)) areas.add(area);
			switch (rule) {
				case NO_DAMAGE, NO_FALL_DAMAGE, NO_PVP, NO_VOID -> cancel(EntityDamageEvent.class, this::isHarmless);
				case NO_HUNGER -> cancel(FoodLevelChangeEvent.class, event -> event.getFoodLevel() < event.getEntity().getFoodLevel()
						&& has(Rule.NO_HUNGER, event.getEntity()));
				case NO_TARGETS -> cancel(EntityTargetEvent.class, event -> event.getTarget() instanceof Player player && has(Rule.NO_TARGETS, player));
				case NO_MONSTERS, NO_MOBS -> cancel(CreatureSpawnEvent.class, event -> isUnwanted(event.getEntity(), event.getSpawnReason()));
			}
			boolean isAboutMobs = rule == Rule.NO_MONSTERS || rule == Rule.NO_MOBS;
			if (isAboutMobs && heard.add(ChunkLoadEvent.class)) script.listen(ChunkLoadEvent.class, EventPriority.MONITOR, this::lookAtNew);
		}
	}

	/** First of all, so that other code sees that it's cancelled, and can allow it again. */
	private <E extends Event & Cancellable> void cancel(Class<E> type, Predicate<E> isForbidden) {
		if (!heard.add(type)) return;
		script.listen(type, EventPriority.LOWEST, event -> {
			if (isForbidden.test(event)) event.setCancelled(true);
		});
	}

	/** @param who may be null */
	private boolean has(Rule rule, Entity who) {
		return who != null && ruled.getOrDefault(rule, List.of()).stream().anyMatch(area -> area.contains(who));
	}

	private boolean isHarmless(EntityDamageEvent event) {
		if (!(event.getEntity() instanceof Player player) || event.getCause() == DamageCause.KILL) return false;
		if (event.getCause() == DamageCause.VOID) return has(Rule.NO_VOID, player);
		if (event.getCause() == DamageCause.FALL && has(Rule.NO_FALL_DAMAGE, player)) return true;
		Player attacker = event instanceof EntityDamageByEntityEvent by ? attacker(by) : null;
		return has(Rule.NO_DAMAGE, player) || has(Rule.NO_DAMAGE, attacker)
				|| attacker != null && !attacker.equals(player) && (has(Rule.NO_PVP, player) || has(Rule.NO_PVP, attacker));
	}

	/** Also the one who lit the TNT. */
	private static Player attacker(EntityDamageByEntityEvent event) {
		Player player = player(event.getDamager());
		return player == null && event.getDamageSource().getCausingEntity() instanceof Player behind ? behind : player;
	}

	private boolean isUnwanted(Entity mob, SpawnReason reason) {
		// The ones that a script made up are there because it wants them.
		if (BY_THEMSELVES.contains(reason) && has(Rule.NO_MOBS, mob) && !ScriptMob.ALL.isMarked(mob.getPersistentDataContainer())) return true;
		return switch (reason) {
			case COMMAND, CUSTOM, SPAWNER_EGG -> false;
			default -> mob instanceof Enemy && has(Rule.NO_MONSTERS, mob);
		};
	}

	/** Some mobs come together with a new part of the world, and nobody hears about them. */
	private void lookAtNew(ChunkLoadEvent event) {
		if (!event.isNewChunk()) return;
		Chunk chunk = event.getChunk();
		if (Stream.of(Rule.NO_MONSTERS, Rule.NO_MOBS).flatMap(rule -> ruled.getOrDefault(rule, List.of()).stream())
				.noneMatch(area -> area.world.equals(chunk.getWorld()))) return;
		script.later("area", 1, () -> {
			if (!chunk.isLoaded()) return;
			for (Entity entity : chunk.getEntities()) {
				if (entity instanceof Mob && !Spot.isWanted(entity) && isUnwanted(entity, SpawnReason.NATURAL)) entity.remove();
			}
		});
	}

	void guard(Area area) {
		if (!guarded.contains(area)) guarded.add(area);
		if (guards) return;
		guards = true;
		guard(BlockBreakEvent.class, BlockBreakEvent::getBlock, BlockBreakEvent::getPlayer);
		guard(BlockPlaceEvent.class, BlockPlaceEvent::getBlock, BlockPlaceEvent::getPlayer);
		guard(PlayerBucketEmptyEvent.class, PlayerBucketEmptyEvent::getBlock, PlayerBucketEmptyEvent::getPlayer);
		guard(PlayerBucketFillEvent.class, PlayerBucketFillEvent::getBlock, PlayerBucketFillEvent::getPlayer);
		guard(BlockFertilizeEvent.class, BlockFertilizeEvent::getBlock, BlockFertilizeEvent::getPlayer);
		guard(PlayerOpenSignEvent.class, event -> event.getSign().getBlock(), PlayerOpenSignEvent::getPlayer);
		guard(PlayerFlowerPotManipulateEvent.class, PlayerFlowerPotManipulateEvent::getFlowerpot, PlayerFlowerPotManipulateEvent::getPlayer);
		// Jumping on fields and turtle eggs. Pressure plates still work.
		guard(PlayerInteractEvent.class, event -> event.getAction() == Action.PHYSICAL && isFragile(event.getClickedBlock())
				? event.getClickedBlock() : null, PlayerInteractEvent::getPlayer);
		guard(EntityChangeBlockEvent.class, event -> event.getEntity() instanceof FallingBlock ? null : event.getBlock(),
				event -> player(event.getEntity()));
		guard(BlockBurnEvent.class, BlockBurnEvent::getBlock, _ -> null);
		guard(BlockIgniteEvent.class, BlockIgniteEvent::getBlock, BlockIgniteEvent::getPlayer);
		guard(BlockFromToEvent.class, event -> isGuarded(event.getBlock()) ? null : event.getToBlock(), _ -> null);

		guard(HangingPlaceEvent.class, event -> block(event.getEntity()), HangingPlaceEvent::getPlayer);
		guard(HangingBreakEvent.class, event -> block(event.getEntity()),
				event -> event instanceof HangingBreakByEntityEvent by ? player(by.getRemover()) : null);
		guard(PlayerArmorStandManipulateEvent.class, event -> block(event.getRightClicked()), PlayerArmorStandManipulateEvent::getPlayer);
		guard(PlayerInteractEntityEvent.class, event -> event.getRightClicked() instanceof ItemFrame frame ? block(frame) : null,
				PlayerInteractEntityEvent::getPlayer);
		guard(EntityDamageByEntityEvent.class, event -> event.getEntity() instanceof ItemFrame || event.getEntity() instanceof ArmorStand
				? block(event.getEntity()) : null, event -> player(event.getDamager()));

		script.listen(EntityExplodeEvent.class, EventPriority.LOWEST, event -> event.blockList().removeIf(this::isGuarded));
		script.listen(BlockExplodeEvent.class, EventPriority.LOWEST, event -> event.blockList().removeIf(this::isGuarded));
		script.listen(BlockPistonExtendEvent.class, EventPriority.LOWEST, event -> {
			if (reachesIn(event.getBlock(), event.getBlocks(), event.getDirection())) event.setCancelled(true);
		});
		script.listen(BlockPistonRetractEvent.class, EventPriority.LOWEST, event -> {
			if (reachesIn(event.getBlock(), event.getBlocks(), event.getDirection())) event.setCancelled(true);
		});
	}

	/**
	 * First of all, so that other code sees that it's cancelled, and can allow it again.
	 *
	 * @param where the block that would change, or null when it's fine
	 * @param who null when it's not a player
	 */
	private <E extends Event & Cancellable> void guard(Class<E> type, Function<E, Block> where, Function<E, Player> who) {
		script.listen(type, EventPriority.LOWEST, event -> {
			Block block = where.apply(event);
			if (block == null) return;
			for (Area area : guarded) {
				if (area.contains(block) && !area.lets(who.apply(event))) event.setCancelled(true);
			}
		});
	}

	private boolean isGuarded(Block block) {
		return guarded.stream().anyMatch(area -> area.contains(block));
	}

	/** A piston in the area can do what it wants. */
	private boolean reachesIn(Block piston, List<Block> moved, BlockFace direction) {
		return !isGuarded(piston) && Stream.concat(Stream.of(piston.getRelative(direction)),
				moved.stream().flatMap(block -> Stream.of(block, block.getRelative(direction)))).anyMatch(this::isGuarded);
	}

	private static boolean isFragile(Block block) {
		return switch (block.getType()) {
			case FARMLAND, TURTLE_EGG, SNIFFER_EGG -> true;
			default -> false;
		};
	}

	private static Block block(Entity entity) {
		return entity.getLocation().getBlock();
	}

	/** Who did it, also when it was with an arrow. Null when it wasn't a player. */
	private static Player player(Entity entity) {
		if (entity instanceof Projectile shot && shot.getShooter() instanceof Player shooter) return shooter;
		return entity instanceof Player player ? player : null;
	}
}
