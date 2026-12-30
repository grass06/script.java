package dev.scriptjava;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;

/**
 * What an explosion breaks when own blocks are there. The server thinks that these are as soft as mushrooms. So this does the
 * same as the server once more, with how hard they really are: it goes into more than 1000 directions, and everything in the
 * way takes strength from the explosion.
 */
final class Blast {
	/** From one place that it looks at to the next one. */
	private static final double STEP = 0.3;
	/** What it loses with each step, also in air. */
	private static final double LOSS = 0.225;
	/** In each direction it has between 0.7 and 1.3 times its strength. */
	private static final double MOST = 1.3;
	private static final double LUCK = 0.6;

	/**
	 * How much a block takes with each step.
	 *
	 * @param server what the server thinks
	 */
	record Cost(double server, double real) {
		static final Cost AIR = new Cost(0, 0);

		/** With numbers like {@link org.bukkit.Material#getBlastResistance}. */
		static Cost of(float server, float real) {
			return new Cost((server + 0.3) * STEP, (real + 0.3) * STEP);
		}
	}

	private record Place(int x, int y, int z) {}

	private final World world;
	private final Function<Block, Cost> costs;
	private final Map<Place, Cost> known = new HashMap<>();
	private final Set<Place> broken = new HashSet<>();
	/** Where it can only get in the opinion of the server. */
	private final Set<Place> hidden = new HashSet<>();

	/** @param hit what the server wants to break */
	Blast(Location middle, float power, List<Block> hit, Function<Block, Cost> costs) {
		world = middle.getWorld();
		this.costs = costs;
		Vector start = middle.toVector();
		double far = 1 + hit.stream().mapToDouble(block -> start.distance(new Vector(block.getX() + 0.5, block.getY() + 0.5, block.getZ() + 0.5))).max().orElse(0);
		Set<Place> reached = new HashSet<>();
		for (int x = 0; x < 16; x++) {
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					// To the outside of a cube
					if (x % 15 != 0 && y % 15 != 0 && z % 15 != 0) continue;
					Vector step = new Vector(x / 7.5 - 1, y / 7.5 - 1, z / 7.5 - 1).normalize().multiply(STEP);
					go(start.clone(), step, (int) (far / STEP), power, reached);
				}
			}
		}
		hidden.removeAll(reached);
	}

	private void go(Vector at, Vector step, int steps, float power, Set<Place> reached) {
		double server = power * MOST;
		double real = server;
		double weaker = power * LUCK * Math.random();
		for (int i = 0; i <= steps && server > 0; i++) {
			Place place = new Place(at.getBlockX(), at.getBlockY(), at.getBlockZ());
			Cost cost = cost(place);
			if (cost != Cost.AIR) {
				server -= cost.server;
				real -= cost.real;
				if (real > weaker) broken.add(place);
				if (real > 0) reached.add(place);
				else if (server > 0) hidden.add(place);
			}
			server -= LOSS;
			real -= LOSS;
			at.add(step);
		}
	}

	private Cost cost(Place place) {
		return known.computeIfAbsent(place, _ -> costs.apply(world.getBlockAt(place.x, place.y, place.z)));
	}

	/** Whether this one that the server wants to break really breaks. */
	boolean breaks(Block block) {
		Place place = new Place(block.getX(), block.getY(), block.getZ());
		Cost cost = cost(place);
		return cost.server == cost.real ? !hidden.contains(place) : broken.contains(place);
	}
}
