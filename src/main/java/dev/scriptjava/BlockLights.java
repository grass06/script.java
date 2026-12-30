package dev.scriptjava;

import dev.scriptjava.BlockKinds.Known;
import java.util.List;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * The light of own blocks. What they really are can't shine, so there are invisible blocks with light on the sides of a lamp, the
 * ones that Minecraft has for people who make maps. The chunk remembers them, so that they go away again.
 */
final class BlockLights {
	private static final List<BlockFace> SIDES = List.of(BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST);
	/** How far away from the lamp it can be, when there's something in between that light goes through, like a carpet. */
	private static final int FAR = 3;
	private static final int UNKNOWN = -1;
	private static final String KEY = "light";
	private static final String AIR = "minecraft:air";
	private static final String STILL_WATER = "minecraft:water[level=0]";

	private final Platform platform;
	private final OwnBlocks blocks;
	private final OwnBlocks.Game game;

	BlockLights(Platform platform, OwnBlocks blocks, OwnBlocks.Game game) {
		this.platform = platform;
		this.blocks = blocks;
		this.game = game;
	}

	private static boolean isInWorld(Block block) {
		return block.getY() >= block.getWorld().getMinHeight() && block.getY() < block.getWorld().getMaxHeight();
	}

	private boolean isLoaded(Block block) {
		return platform.isLoaded(block.getLocation());
	}

	/** Whether there's room for light, or one already. */
	private static boolean isFree(Block block) {
		return switch (block.getType()) {
			case AIR, CAVE_AIR, VOID_AIR, LIGHT -> true;
			case WATER -> block.getBlockData().getAsString().equals(STILL_WATER);
			default -> false;
		};
	}

	/**
	 * Puts the light on the sides of a lamp.
	 *
	 * @param isNew whether to look at the lights that are there already too
	 */
	void shine(Block lamp, boolean isNew) {
		for (BlockFace side : SIDES) {
			Block next = lamp;
			for (int away = 1; away <= FAR; away++) {
				next = next.getRelative(side);
				if (!isInWorld(next) || !isLoaded(next)) break;
				if (isFree(next)) {
					if (isNew || next.getType() != Material.LIGHT) check(next);
					break;
				}
				if (!game.letsLightThrough(next)) break;
			}
		}
	}

	/** After a lamp is gone. */
	void checkAround(Block lamp) {
		for (BlockFace side : SIDES) {
			Block next = lamp;
			for (int away = 1; away <= FAR; away++) {
				next = next.getRelative(side);
				if (isInWorld(next) && isLoaded(next) && next.getType() == Material.LIGHT) check(next);
			}
		}
	}

	/** Looks at all lights that a part of a world has from lamps. */
	void check(Chunk chunk) {
		PlaceKeys.forEach(chunk.getPersistentDataContainer(), KEY, (place, _) ->
				check(chunk.getWorld().getBlockAt(place.getBlockX(), place.getBlockY(), place.getBlockZ())));
	}

	/** Makes one place as bright as it has to be now. */
	private void check(Block place) {
		int level = levelAt(place);
		if (level == UNKNOWN) return;
		NamespacedKey key = PlaceKeys.of(KEY, place.getX(), place.getY(), place.getZ());
		PersistentDataContainer data = place.getChunk().getPersistentDataContainer();
		boolean isOurs = data.has(key);
		boolean isLight = place.getType() == Material.LIGHT;
		String now = place.getBlockData().getAsString();
		boolean isInWater = isLight ? now.contains("waterlogged=true") : now.equals(STILL_WATER);
		String right = "minecraft:light[level=" + level + ",waterlogged=" + isInWater + "]";
		// Someone can have put it there who makes a map. But when it's just like ours, it came with a building.
		if (isLight && !isOurs && (level == 0 || !now.equals(right))) return;
		if (level > 0 && isFree(place)) {
			if (!now.equals(right)) place.setBlockData(game.data(right), false);
			if (!isOurs) data.set(key, PersistentDataType.BYTE, (byte) 1);
		} else {
			if (isLight) place.setBlockData(game.data(isInWater ? STILL_WATER : AIR), false);
			if (isOurs) data.remove(key);
		}
	}

	/** How bright the lamps make this place, or {@link #UNKNOWN} while some of what's around it isn't there. */
	private int levelAt(Block place) {
		int level = 0;
		boolean isSure = true;
		for (BlockFace side : SIDES) {
			Block next = place;
			for (int away = 1; away <= FAR; away++) {
				next = next.getRelative(side);
				if (!isInWorld(next)) break;
				Known known = isLoaded(next) ? blocks.knownAt(next) : null;
				ScriptBlock own = blocks.running(known);
				if (!isLoaded(next) || known != null && own == null) {
					isSure = false;
					break;
				}
				if (own != null && own.light > 0) {
					level = Math.max(level, own.light - away);
					break;
				}
				if (isFree(next) || !game.letsLightThrough(next)) break;
			}
		}
		return level > 0 || isSure ? level : UNKNOWN;
	}
}
