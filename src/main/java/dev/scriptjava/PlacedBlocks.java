package dev.scriptjava;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.block.Block;

/**
 * Knows where the own blocks are that do something by themselves, like with {@link ScriptBlock#every}. Nothing says so when a
 * command or another plugin puts one somewhere, so this looks through the loaded parts of the worlds again and again.
 */
final class PlacedBlocks {
	/** Something that a block does again and again. */
	static final class Clock {
		private final long ticks;
		/** Nobody should notice it. So it's also for blocks far away from players, and never for all of them in the same moment. */
		private final boolean isQuiet;
		private final Consumer<Block> code;
		/** Who has their turn together: the ones with the same rest when their time is divided by the ticks. Null before the first tick. */
		private Map<Long, Set<Block>> turns;

		Clock(long ticks, boolean isQuiet, Consumer<Block> code) {
			this.ticks = Math.max(1, ticks);
			this.isQuiet = isQuiet;
			this.code = code;
		}

		boolean isQuiet() {
			return isQuiet;
		}

		private long turn(Block block, Placed placed) {
			return Math.floorMod(isQuiet ? someNumber(block) : placed.since, ticks);
		}

		private void add(Block block, Placed placed) {
			if (turns != null) turns.computeIfAbsent(turn(block, placed), _ -> new LinkedHashSet<>()).add(block);
		}

		private void remove(Block block, Placed placed) {
			if (turns == null) return;
			turns.computeIfPresent(turn(block, placed), (_, blocks) -> {
				blocks.remove(block);
				return blocks.isEmpty() ? null : blocks;
			});
		}
	}

	/** @param since when its time started. Less than 0 when nobody knows that */
	private record Placed(String name, long since) {}

	/** 16 by 16 blocks of a world. */
	private record Part(World world, int x, int z) {
		private static Part of(Block block) {
			return new Part(block.getWorld(), block.getX() >> 4, block.getZ() >> 4);
		}
	}

	/** So long after it started to look through all of them, it starts again. */
	private static final int ROUND_TICKS = 100;
	/** How long it looks for them in one tick, in nanoseconds. */
	private static final long LOOK_TIME = 500_000;

	private final Platform platform;
	private final OwnBlocks blocks;
	private final OwnBlocks.Game game;
	private final Map<Part, Map<Block, Placed>> all = new HashMap<>();
	private final Deque<Chunk> toLookAt = new ArrayDeque<>();
	/** The kinds of mushroom blocks that it looks for. */
	private Set<String> kinds = Set.of();
	private long now;
	private long nextRound;
	private boolean isNew = true;

	PlacedBlocks(Platform platform, OwnBlocks blocks, OwnBlocks.Game game) {
		this.platform = platform;
		this.blocks = blocks;
		this.game = game;
	}

	/** Blocks next to each other have different ones. */
	private static long someNumber(Block block) {
		return Math.floorMod(block.getX() * 961L + block.getY() * 31L + block.getZ(), 1 << 30);
	}

	/** When a script says something new about its blocks. */
	void lookAgain() {
		isNew = true;
	}

	/** When a part of a world is loaded. */
	void look(Chunk chunk) {
		toLookAt.addFirst(chunk);
	}

	void tick() {
		now++;
		List<ScriptBlock> busy = blocks.all.things().stream().filter(block -> !block.clocks.isEmpty() && blocks.all.named(block.name) == block).toList();
		if (isNew || !busy.isEmpty() && toLookAt.isEmpty() && now >= nextRound) startRound();
		long end = System.nanoTime() + LOOK_TIME;
		while (!toLookAt.isEmpty() && System.nanoTime() < end) lookAt(toLookAt.poll());
		for (ScriptBlock block : busy) {
			for (Clock clock : block.clocks) run(block, clock);
		}
	}

	private void startRound() {
		isNew = false;
		nextRound = now + ROUND_TICKS;
		kinds = blocks.known().stream().filter(known -> {
			ScriptBlock own = blocks.all.named(known.name());
			// When it isn't a mushroom block now, these are from the time before that.
			return own != null && (!own.clocks.isEmpty() || own.isRemembered());
		}).flatMap(known -> known.kinds().stream()).collect(Collectors.toSet());
		toLookAt.clear();
		toLookAt.addAll(platform.loadedChunks());
	}

	private void lookAt(Chunk chunk) {
		if (!chunk.isLoaded()) return;
		Map<Block, String> found = new HashMap<>();
		if (!kinds.isEmpty()) game.find(chunk, kinds, (block, kind) -> addBusy(found, block, blocks.renew(block, kind)));
		blocks.models.in(chunk, (block, name) -> addBusy(found, block, blocks.all.named(name)));
		Map.copyOf(all.getOrDefault(new Part(chunk.getWorld(), chunk.getX(), chunk.getZ()), Map.of())).forEach((block, placed) -> {
			if (!placed.name.equals(found.get(block))) leave(block, placed);
		});
		found.forEach((block, name) -> {
			if (at(block) != null) return;
			put(block, new Placed(name, -1 - someNumber(block)));
			if (blocks.all.named(name).light > 0) blocks.lights.shine(block, true);
		});
		blocks.lights.check(chunk);
	}

	private static void addBusy(Map<Block, String> found, Block block, ScriptBlock own) {
		if (own != null && !own.clocks.isEmpty()) found.put(block, own.name);
	}

	private Placed at(Block block) {
		return all.getOrDefault(Part.of(block), Map.of()).get(block);
	}

	private void put(Block block, Placed placed) {
		all.computeIfAbsent(Part.of(block), _ -> new HashMap<>()).put(block, placed);
		for (Clock clock : blocks.all.named(placed.name).clocks) clock.add(block, placed);
	}

	private void forget(Block block, Placed placed) {
		all.computeIfPresent(Part.of(block), (_, there) -> {
			there.remove(block);
			return there.isEmpty() ? null : there;
		});
		ScriptBlock own = blocks.all.named(placed.name);
		if (own != null) own.clocks.forEach(clock -> clock.remove(block, placed));
	}

	/** When it isn't in the world any more. */
	private void leave(Block block, Placed placed) {
		forget(block, placed);
		ScriptBlock own = blocks.all.named(placed.name);
		if (own != null && own.light > 0) blocks.lights.checkAround(block);
	}

	/** Right after a player or a script put one there. Its time starts now. */
	void add(Block block, ScriptBlock own) {
		Placed before = at(block);
		if (before != null) leave(block, before);
		if (own.clocks.isEmpty()) return;
		put(block, new Placed(own.name, now));
		if (own.light > 0) blocks.lights.shine(block, true);
	}

	/** Right after something can have taken it away. */
	void check(Block block) {
		Placed placed = at(block);
		if (placed != null && platform.isLoaded(block.getLocation()) && !isThere(block, placed)) leave(block, placed);
	}

	private boolean isThere(Block block, Placed placed) {
		ScriptBlock own = blocks.at(block);
		return own != null && own.name.equals(placed.name);
	}

	private void run(ScriptBlock own, Clock clock) {
		if (clock.turns == null) {
			clock.turns = new HashMap<>();
			all.values().forEach(there -> there.forEach((block, placed) -> {
				if (placed.name.equals(own.name)) clock.add(block, placed);
			}));
		}
		for (Block block : List.copyOf(clock.turns.getOrDefault(now % clock.ticks, Set.of()))) {
			Placed placed = at(block);
			// The code for another one can have replaced it in this moment.
			if (placed == null || !placed.name.equals(own.name) || placed.since == now) continue;
			if (!platform.isLoaded(block.getLocation())) forget(block, placed);
			else if (!isThere(block, placed)) leave(block, placed);
			else if (clock.isQuiet || game.isAwake(block)) clock.code.accept(block);
		}
	}
}
