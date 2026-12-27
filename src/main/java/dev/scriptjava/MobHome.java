package dev.scriptjava;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.AbstractNautilus;
import org.bukkit.entity.Axolotl;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Guardian;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.WaterMob;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.NumberConversions;

/**
 * Where one kind of mob appears by itself, as long as players are there. It only counts the ones that came from here, and
 * they're never saved with the world.
 */
abstract class MobHome<T extends LivingEntity> {
	/** After one was killed, until the next one comes. */
	static final long USUAL_PAUSE = 100;
	private static final int LOOK_TICKS = 20;
	/** Those that need water around them. */
	private static final List<Class<?>> SWIMMERS = List.of(WaterMob.class, Guardian.class, Axolotl.class, AbstractNautilus.class);

	/** Where one was killed. In ticks, like {@link #now}. */
	private record Gap(Location place, long until) {}

	final ScriptMob<T> kind;
	final ScriptRuntime script;
	/** Only its name, because worlds can be deleted and made again. */
	private final String world;
	final int most;
	private final long pause;
	private final boolean isSwimmer;
	private final List<T> mobs = new ArrayList<>();
	private final List<Gap> gaps = new ArrayList<>();
	private long now;
	/** How big a normal one is. 0 until the first one comes. */
	private double width;
	private double height;

	private MobHome(ScriptMob<T> kind, World world, int most, long pause) {
		this.kind = kind;
		this.world = world.getName();
		this.most = most;
		this.pause = pause;
		script = kind.script;
		isSwimmer = SWIMMERS.stream().anyMatch(type -> type.isAssignableFrom(kind.type));
	}

	/** @param players the ones that mobs can appear for */
	abstract void look(World world, List<Player> players);

	/** Whether one that got there has to go. */
	abstract boolean isTooFar(Location place, List<Player> everyone);

	void open() {
		script.every(kind.name, LOOK_TICKS, _ -> look());
	}

	void close() {
		mobs.forEach(Entity::remove);
	}

	private void look() {
		now += LOOK_TICKS;
		gaps.removeIf(gap -> gap.until <= now);
		mobs.removeIf(this::isGone);
		World world = script.platform().world(this.world);
		if (world == null) return;
		List<Player> everyone = world.getPlayers();
		boolean isForbidden = world.getDifficulty() == Difficulty.PEACEFUL && Enemy.class.isAssignableFrom(kind.type);
		mobs.removeIf(mob -> {
			if (!isForbidden && !isTooFar(mob.getLocation(), everyone)) return false;
			mob.remove();
			return true;
		});
		if (isForbidden) return;
		look(world, everyone.stream().filter(player -> !player.isDead() && player.getGameMode() != GameMode.SPECTATOR).toList());
	}

	private boolean isGone(T mob) {
		Location place = mob.getLocation();
		boolean isLoaded = script.platform().isLoaded(place);
		if (isLoaded && !mob.isDead()) return false;
		// Nobody killed it when that part of the world isn't there any more.
		if (isLoaded) gaps.add(new Gap(place, now + pause));
		return true;
	}

	/** How many there are where this is true. The ones that were killed a moment ago still count. */
	final long count(Predicate<Location> where) {
		return mobs.stream().map(Entity::getLocation).filter(where).count() + gaps.stream().map(Gap::place).filter(where).count();
	}

	/** Whether one of them can stand there. */
	final boolean fits(Block feet) {
		World world = feet.getWorld();
		if (!world.isChunkLoaded(feet.getX() >> 4, feet.getZ() >> 4)) return false;
		if (isSwimmer ? feet.getType() != Material.WATER : !Area.hasRoom(feet)) return false;
		if (height == 0) {
			T example = world.createEntity(feet.getLocation(), kind.type);
			width = example.getWidth();
			height = example.getHeight();
		}
		Location middle = middle(feet);
		double half = width * kind.size() / 2;
		return !world.hasCollisionsIn(new BoundingBox(middle.getX() - half, middle.getY(), middle.getZ() - half,
				middle.getX() + half, middle.getY() + height * kind.size(), middle.getZ() + half));
	}

	static Location middle(Block feet) {
		return new Location(feet.getWorld(), feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
	}

	static boolean isNear(Location place, Location other, double blocks) {
		return place.getWorld().equals(other.getWorld()) && place.distanceSquared(other) <= blocks * blocks;
	}

	final void spawn(Location place) {
		if (kind.isTaken()) return;
		place.setYaw(Script.random(0, 359));
		T added = script.platform().spawnMob(place, kind.type, SpawnReason.NATURAL, mob -> {
			// In a world, the game takes the ones away that nobody meets. Then others come.
			mob.setRemoveWhenFarAway(this instanceof Around);
			kind.change(mob);
			mob.setPersistent(false);
		});
		if (kind.all().contains(added)) mobs.add(added);
		// Another plugin said no, or another script has a mob with the same name.
		else added.remove();
	}

	/** Around every player of a world. */
	static final class Around<T extends LivingEntity> extends MobHome<T> {
		/** So far away that nobody sees one appear, and so near that they still meet it. */
		private static final int NEAREST = 24;
		private static final int FARTHEST = 48;
		/** How much higher or lower than the player it can be. */
		private static final int UP = 10;
		private static final int DOWN = 16;
		/** The ones that are around a player. */
		private static final int REACH = 64;
		private static final int TOO_FAR = 96;
		/** In percent, for each player and look. */
		private static final int CHANCE = 25;
		private static final int TRIES = 4;

		private final Predicate<Location> where;

		Around(ScriptMob<T> kind, World world, int most, Predicate<Location> where) {
			super(kind, world, most, USUAL_PAUSE);
			this.where = where;
		}

		@Override
		void look(World world, List<Player> players) {
			List<Location> places = players.stream().map(Player::getLocation).toList();
			for (Location player : places) {
				if (isFull(player) || !Script.chance(CHANCE)) continue;
				for (int i = 0; i < TRIES; i++) {
					Location place = randomPlace(player);
					// It also counts for others who are there.
					if (place == null || places.stream().anyMatch(other -> isNear(place, other, NEAREST) || isNear(place, other, REACH) && isFull(other))
							|| !isRight(place)) continue;
					spawn(place);
					break;
				}
			}
		}

		private boolean isFull(Location player) {
			return count(place -> isNear(place, player, REACH)) >= most;
		}

		/** Null when there's no room. */
		private Location randomPlace(Location player) {
			double angle = Script.random(0, 2 * Math.PI);
			double distance = Script.random((double) NEAREST, FARTHEST);
			int x = NumberConversions.floor(player.getX() + Math.cos(angle) * distance);
			int z = NumberConversions.floor(player.getZ() + Math.sin(angle) * distance);
			// From above, because most players are on the ground, and not in the caves below it.
			for (int y = player.getBlockY() + UP; y >= player.getBlockY() - DOWN; y--) {
				Block feet = player.getWorld().getBlockAt(x, y, z);
				if (fits(feet)) return middle(feet);
			}
			return null;
		}

		private boolean isRight(Location place) {
			boolean[] isRight = {false};
			script.run(kind.name, () -> isRight[0] = where.test(place.clone()));
			return isRight[0];
		}

		@Override
		boolean isTooFar(Location place, List<Player> everyone) {
			return everyone.stream().noneMatch(player -> isNear(place, player.getLocation(), TOO_FAR));
		}
	}

	/** Always the same number in an area. */
	static final class Inside<T extends LivingEntity> extends MobHome<T> {
		/** When nobody is as near as that, nothing happens. The mobs don't get farther away from the area either. */
		private static final int REACH = 48;
		/** They only appear nearer to a player when there's no other place. */
		private static final int NEAREST = 8;
		private static final int TRIES = 20;

		private final Area area;

		Inside(ScriptMob<T> kind, Area area, int most, long pause) {
			super(kind, area.world, most, pause);
			this.area = area;
		}

		@Override
		void look(World world, List<Player> players) {
			List<Location> near = players.stream().map(Player::getLocation).filter(place -> area.distance(place) <= REACH).toList();
			if (near.isEmpty() || count(_ -> true) >= most) return;
			Location best = null;
			double farthest = -1;
			for (int i = 0; i < TRIES && farthest < NEAREST; i++) {
				Location place = area.randomSpot(1, this::fits);
				if (place == null) continue;
				double distance = near.stream().mapToDouble(place::distance).min().orElseThrow();
				if (distance <= farthest) continue;
				best = place;
				farthest = distance;
			}
			if (best != null) spawn(best);
		}

		@Override
		boolean isTooFar(Location place, List<Player> everyone) {
			return area.distance(place) > REACH;
		}
	}
}
