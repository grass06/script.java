package dev.scriptjava;

import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.generator.ChunkGenerator.ChunkData;
import org.bukkit.generator.LimitedRegion;

/**
 * A block of Minecraft or one of a script, for the ground of worlds.
 *
 * @param data null when it's the usual one of its type
 */
record AnyBlock(Material type, BlockData data) {
	AnyBlock(Material type) {
		this(type, null);
	}

	private AnyBlock(BlockData data) {
		this(data.getMaterial(), data);
	}

	/** @param block a material, a {@link ScriptBlock} or block data */
	static AnyBlock of(Object block, OwnBlocks blocks) {
		return switch (block) {
			case ScriptBlock own when own.isRemembered() ->
					throw new IllegalArgumentException("The block '" + own.name + "' " + own.more() + ", so the ground can't be made of it. It can stand on it, with scatter.");
			case ScriptBlock own -> new AnyBlock(own.data());
			case BlockData data -> new AnyBlock(data);
			case Material type when blocks.isBlock(type) -> new AnyBlock(type);
			case Material type -> throw new IllegalArgumentException("Material." + type + " isn't a block.");
			case null, default -> throw new IllegalArgumentException(block + " isn't a block. Write one like Material.STONE, or make your own with customBlock.");
		};
	}

	/** Fills one place of a new chunk from the lowest y to the highest one. */
	void fill(ChunkData chunk, int x, int z, int lowest, int highest) {
		if (data == null) chunk.setRegion(x, lowest, z, x + 1, highest + 1, z + 1, type);
		else chunk.setRegion(x, lowest, z, x + 1, highest + 1, z + 1, data);
	}

	void put(LimitedRegion region, int x, int y, int z) {
		if (data == null) region.setType(x, y, z, type);
		else region.setBlockData(x, y, z, data);
	}

	boolean isAt(LimitedRegion region, int x, int y, int z) {
		return data == null ? region.getType(x, y, z) == type : region.getBlockData(x, y, z).equals(data);
	}
}
