package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import org.bukkit.Chunk;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.NumberConversions;

/** A world that's all air at first. Two with the same name are the same world. */
final class FakeWorld implements InvocationHandler {
	private record Place(int x, int y, int z) {}

	final Map<Object, Material> blocks = new HashMap<>();
	final List<Entity> entities = new ArrayList<>();
	final List<BlockPopulator> populators = new ArrayList<>();
	/** What all blocks have, like "[facing=east]". */
	String blockStates = "";
	/** The text of the ones that are more than their type, by their place. */
	private final Map<Object, String> kinds = new HashMap<>();
	/** Everything below this height is stone. */
	int ground = Integer.MIN_VALUE;
	Difficulty difficulty = Difficulty.NORMAL;
	/** By the numbers of the chunk. */
	BiPredicate<Integer, Integer> isLoaded = (_, _) -> true;
	private final FakeData data = new FakeData();
	private final Map<Place, FakeData> chunks = new HashMap<>();
	/** By the box of 4 by 4 by 4 blocks. All others are plains. */
	final Map<Object, Biome> biomes = new HashMap<>();
	/** Gets every place where the biome is set, like "0 64 0". */
	Consumer<String> onBiome = _ -> {};
	/** The chunks that were sent to players again, like "0 -1". */
	final List<String> refreshed = new ArrayList<>();
	/** How many of which one, where, and what else it needs. */
	final List<String> particles = new ArrayList<>();
	/** Which one, how loud and how high, and where. */
	final List<String> sounds = new ArrayList<>();
	private final String name;
	private final World world = proxy(World.class, this);
	Location spawn = at(0.5, 64, 0.5);

	FakeWorld(String name) {
		this.name = name;
	}

	World world() {
		return world;
	}

	Biome biomeAt(int x, int y, int z) {
		return biomes.getOrDefault(new Place(x >> 2, y >> 2, z >> 2), Biome.PLAINS);
	}

	Location at(double x, double y, double z) {
		return new Location(world, x, y, z);
	}

	Block block(int x, int y, int z) {
		Place place = new Place(x, y, z);
		return proxy(Block.class, (proxy, method, args) -> switch (method.getName()) {
			case "getX" -> x;
			case "getY" -> y;
			case "getZ" -> z;
			case "getWorld" -> world;
			case "getLocation" -> at(x, y, z);
			case "getChunk" -> chunk(x >> 4, z >> 4);
			case "getType" -> type(place);
			case "isEmpty" -> type(place) == Material.AIR;
			case "setType" -> {
				kinds.remove(place);
				blocks.put(place, (Material) args[0]);
				yield null;
			}
			case "setBlockData" -> {
				kinds.put(place, args[0].toString());
				blocks.put(place, ((BlockData) args[0]).getMaterial());
				yield null;
			}
			case "getBlockData" -> data(kinds.getOrDefault(place, "minecraft:" + type(place).name().toLowerCase(Locale.ROOT) + blockStates));
			case "getBoundingBox" -> isSolid(place) ? new BoundingBox(x, y, z, x + 1, y + 1, z + 1) : new BoundingBox();
			case "isSolid" -> isSolid(place);
			case "isPassable" -> !isSolid(place);
			case "isLiquid" -> type(place) == Material.WATER;
			case "getRelative" -> {
				if (args.length == 3) yield block(x + (int) args[0], y + (int) args[1], z + (int) args[2]);
				BlockFace face = (BlockFace) args[0];
				yield block(x + face.getModX(), y + face.getModY(), z + face.getModZ());
			}
			case "equals" -> args[0] instanceof Block other && other.getX() == x && other.getY() == y && other.getZ() == z;
			case "hashCode" -> place.hashCode();
			case "toString" -> x + " " + y + " " + z;
			default -> throw new UnsupportedOperationException(method.toString());
		});
	}

	/** @param text like "minecraft:ladder[facing=east]" */
	static BlockData data(String text) {
		return proxy(BlockData.class, (proxy, method, args) -> switch (method.getName()) {
			case "getMaterial" -> Material.getMaterial(text.replaceFirst("minecraft:", "").replaceFirst("\\[.*", "").toUpperCase(Locale.ROOT));
			// A torch on a wall is another block, and so is a cauldron with water.
			case "getPlacementMaterial" -> Material.getMaterial(((BlockData) proxy).getMaterial().name().replace("WALL_", "").replace("WATER_", ""));
			case "clone" -> proxy;
			case "equals" -> text.equals(String.valueOf(args[0]));
			case "hashCode" -> text.hashCode();
			default -> text;
		});
	}

	Chunk chunk(int x, int z) {
		FakeData data = chunks.computeIfAbsent(new Place(x, 0, z), _ -> new FakeData());
		return proxy(Chunk.class, (_, method, _) -> switch (method.getName()) {
			case "getX" -> x;
			case "getZ" -> z;
			case "getPersistentDataContainer" -> data.container();
			case "getWorld" -> world;
			case "isLoaded" -> isLoaded.test(x, z);
			case "getEntities" -> entities.stream().filter(entity -> NumberConversions.floor(entity.getX()) >> 4 == x && NumberConversions.floor(entity.getZ()) >> 4 == z)
					.toArray(Entity[]::new);
			default -> throw new UnsupportedOperationException(method.toString());
		});
	}

	/** Calls the code for all blocks in a chunk that have one of these texts. */
	void find(int chunkX, int chunkZ, Set<String> texts, BiConsumer<Block, String> code) {
		Map.copyOf(kinds).forEach((at, text) -> {
			Place place = (Place) at;
			if (place.x >> 4 == chunkX && place.z >> 4 == chunkZ && texts.contains(text)) code.accept(block(place.x, place.y, place.z), text);
		});
	}

	private Material type(Place place) {
		return blocks.getOrDefault(place, place.y < ground ? Material.STONE : Material.AIR);
	}

	private boolean isSolid(Place place) {
		return type(place) != Material.AIR && type(place) != Material.WATER;
	}

	private boolean touchesBlocks(BoundingBox box) {
		for (int x = NumberConversions.floor(box.getMinX()); x < box.getMaxX(); x++) {
			for (int y = NumberConversions.floor(box.getMinY()); y < box.getMaxY(); y++) {
				for (int z = NumberConversions.floor(box.getMinZ()); z < box.getMaxZ(); z++) {
					Place place = new Place(x, y, z);
					if (isSolid(place) && box.getMinY() < y + (type(place).name().endsWith("_CARPET") ? 0.0625 : 1)) return true;
				}
			}
		}
		return false;
	}

	@Override
	public Object invoke(Object proxy, Method method, Object[] args) {
		return switch (method.getName()) {
			case "getName", "toString" -> name;
			case "getPersistentDataContainer" -> data.container();
			case "hashCode" -> name.hashCode();
			case "equals" -> args[0] instanceof World other && other.getName().equals(name);
			case "getSpawnLocation" -> spawn.clone();
			case "getBiome" -> args[0] instanceof Location at ? biomeAt(at.getBlockX(), at.getBlockY(), at.getBlockZ())
					: biomeAt((int) args[0], (int) args[1], (int) args[2]);
			case "setBiome" -> {
				onBiome.accept(args[0] + " " + args[1] + " " + args[2]);
				biomes.put(new Place((int) args[0] >> 2, (int) args[1] >> 2, (int) args[2] >> 2), (Biome) args[3]);
				yield null;
			}
			case "getChunkAt" -> chunk((int) args[0], (int) args[1]);
			case "refreshChunk" -> refreshed.add(args[0] + " " + args[1]);
			case "spawnParticle" -> {
				assertEquals(List.of(0.0, 0.0, 0.0, 0.0), Arrays.asList(args).subList(3, 7));
				Location at = (Location) args[1];
				Object data = switch (args[7]) {
					case Particle.DustOptions dust -> dust.getColor();
					case Particle.Spell spell -> spell.getColor();
					case null, default -> args[7];
				};
				particles.add(args[0] + " " + args[2] + " " + at.getX() + " " + at.getY() + " " + at.getZ() + " " + data);
				yield null;
			}
			case "playSound" -> {
				Location at = (Location) args[0];
				sounds.add(args[1] + " " + args[2] + " " + args[3] + " at " + at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ());
				yield null;
			}
			case "getDifficulty" -> difficulty;
			case "getPopulators" -> populators;
			case "isChunkLoaded" -> isLoaded.test((Integer) args[0], (Integer) args[1]);
			case "hasCollisionsIn" -> touchesBlocks((BoundingBox) args[0]);
			case "createEntity" -> new FakeEntity(((Class<?>) args[1]).asSubclass(Entity.class), (Location) args[0]).entity();
			case "getMinHeight" -> -64;
			case "getHighestBlockYAt" -> {
				Location at = (Location) args[0];
				int y = 319;
				while (y >= -64 && !isSolid(new Place(at.getBlockX(), y, at.getBlockZ()))) y--;
				yield y;
			}
			case "getMaxHeight" -> 320;
			case "getBlockAt" -> args[0] instanceof Location at ? block(at.getBlockX(), at.getBlockY(), at.getBlockZ())
					: block((int) args[0], (int) args[1], (int) args[2]);
			case "getPlayers" -> entities.stream().filter(Player.class::isInstance).toList();
			case "getNearbyEntities" -> entities.stream().filter(entity -> {
				BoundingBox box = (BoundingBox) args[0];
				Location at = entity.getLocation();
				return box.contains(at.getX(), at.getY(), at.getZ());
			}).toList();
			default -> throw new UnsupportedOperationException(method.toString());
		};
	}

	static <T> T proxy(Class<T> type, InvocationHandler handler) {
		return type.cast(Proxy.newProxyInstance(FakeWorld.class.getClassLoader(), new Class<?>[] {type}, handler));
	}
}
