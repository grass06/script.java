package dev.scriptjava;

import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.generator.WorldInfo;

/**
 * Ore and other things for new parts of a world that has its own ground, like the normal one. The server goes through the list of
 * a world on other threads, so there's only one of these in it, and that one stays when no script needs it any more.
 */
final class Additions extends BlockPopulator {
	/** The ground of the game itself. */
	private record Usual(LimitedRegion region, Random random) implements Scatter.Surface {
		/** The server says what's above it. */
		@Override
		public int top(int x, int z) {
			return Math.min(region.getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE), region.getWorld().getMaxHeight() - 1) - 1;
		}

		@Override
		public int floor(int x, int z) {
			int lowest = region.getWorld().getMinHeight();
			int y = top(x, z);
			if (region.getWorld().hasCeiling() && y > lowest) {
				// In the nether there's ground at many heights.
				y = random.nextInt(lowest, y);
				while (y >= lowest && !region.getType(x, y, z).isAir()) y--;
			}
			// Through trees and houses
			while (y >= lowest && !isGround(region.getType(x, y, z))) y--;
			return y;
		}

		/** This list is for sculk in the game, and there's no better one. */
		private static boolean isGround(Material block) {
			return Tag.SCULK_REPLACEABLE.isTagged(block) || block == Material.SNOW_BLOCK || block == Material.PACKED_ICE;
		}

		/** Between trees, and between seas of lava. */
		@Override
		public int tries() {
			return 10;
		}

		@Override
		public boolean isAt(Ground kind, int x, int y, int z) {
			return kind.biome == null || kind.biome.equals(region.getBiome(x, y, z));
		}

		@Override
		public boolean isStone(Ground kind, int x, int y, int z) {
			Material block = region.getType(x, y, z);
			return Tag.BASE_STONE_OVERWORLD.isTagged(block) || Tag.BASE_STONE_NETHER.isTagged(block) || block == Material.END_STONE;
		}
	}

	/** What scripts said. */
	final List<Ground> all = new CopyOnWriteArrayList<>();

	static Additions of(World world) {
		for (BlockPopulator populator : world.getPopulators()) if (populator instanceof Additions additions) return additions;
		Additions additions = new Additions();
		world.getPopulators().add(additions);
		return additions;
	}

	@Override
	public void populate(WorldInfo world, Random random, int chunkX, int chunkZ, LimitedRegion region) {
		new Scatter(new Usual(region, random), region, random).fill(all);
	}
}
