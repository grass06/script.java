package dev.scriptjava;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.generator.LimitedRegion;

/** Puts ore into a new part of a world, and everything that {@link Terrain#scatter} says on the ground. */
final class Scatter {
	/** What the ground of a world is like. */
	interface Surface {
		/** The y of the highest block that ore can be in, or less than the lowest one when there's none. */
		int top(int x, int z);

		/** The y of the ground that something can stand on, or less than the lowest one when there's none. */
		int floor(int x, int z);

		/** How often something looks for a place on the ground until there's a good one. */
		int tries();

		/** Whether this kind of ground is there. */
		boolean isAt(Ground kind, int x, int y, int z);

		/** Whether ore can take the place of this block. */
		boolean isStone(Ground kind, int x, int y, int z);
	}

	private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN};
	/** Between islands, most places for ore are in the air. */
	private static final int TRIES = 30;

	private final Surface surface;
	private final LimitedRegion region;
	private final Random random;

	Scatter(Surface surface, LimitedRegion region, Random random) {
		this.surface = surface;
		this.region = region;
		this.random = random;
	}

	void fill(List<Ground> kinds) {
		for (Ground kind : kinds) {
			for (Terrain.Ore ore : kind.ores) {
				for (int i = times(ore.perChunk()); i > 0; i--) place(ore, kind);
			}
		}
		for (Ground kind : kinds) {
			for (Terrain.Thing thing : kind.things) {
				for (int i = times(thing.perChunk()); i > 0; i--) place(thing, kind);
			}
		}
	}

	/** 2.5 is 2 in one half of the chunks and 3 in the other. */
	private int times(double perChunk) {
		return (int) (perChunk + random.nextDouble());
	}

	private int inChunk(int start) {
		return start + random.nextInt(16);
	}

	private void place(Terrain.Ore ore, Ground kind) {
		int lowest = Math.max(ore.lowest(), region.getWorld().getMinHeight() + 1);
		for (int i = 0; i < TRIES; i++) {
			int x = inChunk(region.getCenterBlockX());
			int z = inChunk(region.getCenterBlockZ());
			int highest = Math.min(ore.highest(), surface.top(x, z));
			int y = highest < lowest ? lowest : random.nextInt(lowest, highest + 1);
			if (!surface.isAt(kind, x, y, z)) return;
			if (highest < lowest || !surface.isStone(kind, x, y, z)) continue;
			grow(ore, kind, x, y, z);
			return;
		}
	}

	/** Goes on next to a random block of the ore, until it's big enough or can't get out of a corner. */
	private void grow(Terrain.Ore ore, Ground kind, int x, int y, int z) {
		List<int[]> blocks = new ArrayList<>();
		blocks.add(new int[] {x, y, z});
		ore.block().put(region, x, y, z);
		for (int i = 0; i < ore.size() * 4 && blocks.size() < ore.size(); i++) {
			int[] from = blocks.get(random.nextInt(blocks.size()));
			BlockFace side = SIDES[random.nextInt(SIDES.length)];
			int[] next = {from[0] + side.getModX(), from[1] + side.getModY(), from[2] + side.getModZ()};
			if (next[1] < ore.lowest() || next[1] > ore.highest() || !region.isInRegion(next[0], next[1], next[2])
					|| !surface.isStone(kind, next[0], next[1], next[2])) continue;
			ore.block().put(region, next[0], next[1], next[2]);
			blocks.add(next);
		}
	}

	private void place(Terrain.Thing thing, Ground kind) {
		for (int i = 0; i < surface.tries(); i++) {
			int x = inChunk(region.getCenterBlockX());
			int z = inChunk(region.getCenterBlockZ());
			int y = surface.floor(x, z);
			if (y < region.getWorld().getMinHeight()) continue;
			if (!surface.isAt(kind, x, y, z)) return;
			// Not over a tunnel, and not where there's something already. Grass doesn't matter.
			if (!region.getType(x, y, z).isSolid() || isTaken(region.getType(x, y + 1, z))) continue;
			kind.place(thing, new Spot(region, random, x, y + 1, z));
			return;
		}
	}

	private static boolean isTaken(Material block) {
		return switch (block) {
			case WATER, LAVA, KELP, KELP_PLANT, SEAGRASS, TALL_SEAGRASS -> true;
			default -> block.isSolid();
		};
	}
}
