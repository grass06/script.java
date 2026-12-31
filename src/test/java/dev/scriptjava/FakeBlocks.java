package dev.scriptjava;

import io.papermc.paper.event.player.PlayerPickBlockEvent;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.RegionAccessor;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** What own blocks need from a server, with numbers that a test can choose. */
final class FakeBlocks implements OwnBlocks.Game {
	/** Like on a real server. Everything else is like wood. */
	private static final Map<Material, Float> RESISTANCES = Map.of(Material.STONE, 6f, Material.DIRT, 0.5f, Material.STRUCTURE_VOID, 0f,
			Material.RED_MUSHROOM_BLOCK, 0.2f, Material.BROWN_MUSHROOM_BLOCK, 0.2f, Material.MUSHROOM_STEM, 0.2f);
	private final FakePlatform platform;
	/** How often it stopped mushroom blocks from changing. */
	int kept;
	/** When it's another server than Paper. */
	boolean isTooDifferent;
	/** How fast someone breaks what they look at now. 1 is as fast as usual. */
	final Map<Player, Double> speeds = new HashMap<>();
	/** How fast everyone breaks a type of block. For all others that's 1. */
	final Map<Material, Double> breakSpeeds = new HashMap<>();
	/** Nobody has the right tool for these. */
	final Set<Material> tooHard = new HashSet<>();
	/** No explosion breaks these, and no piston moves them. */
	final Set<Material> tough = new HashSet<>();
	/** Something happens when someone clicks on these. */
	final Set<Material> reacting = new HashSet<>();
	boolean hasSilkTouch;
	int fortune;
	/** Whether there's room for new blocks. */
	boolean hasRoom = true;
	/** Like "new STONE at 1 2 3" and "broken STONE at 1 2 3". */
	final List<String> sounds = new ArrayList<>();
	/** Like "2 ruby at 1 2 3". */
	final List<String> dropped = new ArrayList<>();
	final List<ItemStack> picked = new ArrayList<>();
	/** How often players saw the pieces of one. */
	int crumbled;
	/** Where nobody is near. */
	final Set<Block> asleep = new HashSet<>();
	/** Like glass. */
	final Set<Material> clear = new HashSet<>(Set.of(Material.BARRIER, Material.STRUCTURE_VOID));
	/** How often it looked through a chunk. */
	int searches;
	/** How much XP Minecraft gives for a block. */
	int usualXp;
	/** More than one block, like a bed. */
	final Set<Material> complicated = new HashSet<>();
	/** Not as high as a whole block. */
	final Map<Material, Double> heights = new HashMap<>();
	/** The items that gave a block their name, like "ruby at 1 2 3". */
	final List<String> dressed = new ArrayList<>();

	FakeBlocks(FakePlatform platform) {
		this.platform = platform;
	}

	private static String at(Block block) {
		return " at " + block.getX() + " " + block.getY() + " " + block.getZ();
	}

	/** Like the server when someone breaks a block: what falls out comes in an event of its own. */
	BlockBreakEvent breakIt(Player player, Block block) {
		BlockBreakEvent event = new BlockBreakEvent(block, player);
		event.setExpToDrop(usualXp);
		platform.fire(event);
		if (!event.isCancelled() && event.isDropItems()) platform.fire(new BlockDropItemEvent(block, null, player, new ArrayList<>()));
		return event;
	}

	@Override
	public BlockData data(String kind) {
		return FakeWorld.data(kind);
	}

	@Override
	public void keepKinds() throws ReflectiveOperationException {
		kept++;
		if (isTooDifferent) throw new NoSuchFieldException("blockUpdates");
	}

	@Override
	public BlockData data(Material block, BlockFace front) {
		String name = "minecraft:" + block.name().toLowerCase(Locale.ROOT);
		return data(front == BlockFace.NORTH ? name : name + "[facing=" + front.name().toLowerCase(Locale.ROOT) + "]");
	}

	@Override
	public boolean isBlock(Material material) {
		return material != Material.STICK && material != Material.TRIAL_KEY;
	}

	@Override
	public boolean isSimple(Material block) {
		return !complicated.contains(block);
	}

	@Override
	public void dress(RegionAccessor where, int x, int y, int z, ItemStack item) {
		dressed.add(item + " at " + x + " " + y + " " + z);
	}

	@Override
	public boolean isTop(Block block, double height) {
		return height == block.getY() + heights.getOrDefault(block.getType(), 1.0);
	}

	@Override
	public void fill(Block block) {}

	@Override
	public Block target(Player player) {
		return ((FakeSender) Proxy.getInvocationHandler(player)).lookingAt;
	}

	@Override
	public double breakSpeed(Player player, Material block) {
		return breakSpeeds.getOrDefault(block, 1.0);
	}

	@Override
	public void changeSpeed(Player player, double times) {
		speeds.put(player, times);
	}

	@Override
	public boolean hasRightTool(Player player, Material block) {
		return !tooHard.contains(block);
	}

	@Override
	public boolean hasSilkTouch(Player player) {
		return hasSilkTouch;
	}

	@Override
	public int fortune(Player player) {
		return fortune;
	}

	@Override
	public boolean reacts(Player player, Block clicked, BlockFace side) {
		return reacting.contains(clicked.getType());
	}

	@Override
	public boolean isReplaceable(Block block) {
		return block.getType() == Material.AIR || block.getType() == Material.SHORT_GRASS || block.getType() == Material.STRUCTURE_VOID;
	}

	@Override
	public boolean place(Player player, Block place, Block against, BlockData block, ItemStack item, EquipmentSlot hand) {
		if (!hasRoom || !isReplaceable(place)) return false;
		BlockData before = place.getBlockData();
		place.setBlockData(block);
		BlockPlaceEvent event = new BlockPlaceEvent(place, state(place, before.getMaterial()), against, item, player, true, hand);
		platform.fire(event);
		if (event.isCancelled()) place.setBlockData(before);
		return !event.isCancelled();
	}

	/** What's in a place before or after something happens. */
	static BlockState state(Block place, Material type) {
		return FakeWorld.proxy(BlockState.class, (_, method, _) -> switch (method.getName()) {
			case "getType" -> type;
			case "getBlock" -> place;
			case "getBlockData" -> FakeWorld.data("minecraft:" + type.name().toLowerCase(Locale.ROOT));
			default -> throw new UnsupportedOperationException(method.toString());
		});
	}

	@Override
	public void playSound(Block at, Material like, boolean isNew) {
		sounds.add((isNew ? "new " : "broken ") + like + at(at));
	}

	@Override
	public void crumble(Block at, ItemStack item) {
		crumbled++;
	}

	@Override
	public void drop(Block at, ItemStack item) {
		dropped.add(item + at(at));
	}

	@Override
	public void changeDrops(BlockDropItemEvent event, List<ItemStack> drops) {
		drops.forEach(item -> drop(event.getBlock(), item));
	}

	@Override
	public float blastResistance(Material block) {
		return tough.contains(block) ? 1200 : RESISTANCES.getOrDefault(block, 3f);
	}

	@Override
	public boolean canBePushed(Material block) {
		return !tough.contains(block);
	}

	@Override
	public void find(Chunk chunk, Set<String> kinds, BiConsumer<Block, String> code) {
		searches++;
		((FakeWorld) Proxy.getInvocationHandler(chunk.getWorld())).find(chunk.getX(), chunk.getZ(), kinds, code);
	}

	@Override
	public boolean isAwake(Block block) {
		return !asleep.contains(block);
	}

	@Override
	public boolean letsLightThrough(Block block) {
		return clear.contains(block.getType());
	}

	@Override
	public void pick(PlayerPickBlockEvent event, ItemStack item) {
		picked.add(item);
	}
}
