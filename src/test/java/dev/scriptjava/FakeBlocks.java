package dev.scriptjava;

import io.papermc.paper.event.player.PlayerPickBlockEvent;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Material;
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

	FakeBlocks(FakePlatform platform) {
		this.platform = platform;
	}

	private static String at(Block block) {
		return " at " + block.getX() + " " + block.getY() + " " + block.getZ();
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
	public boolean isBlock(Material material) {
		return material != Material.STICK;
	}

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
		BlockState replaced = FakeWorld.proxy(BlockState.class, (_, method, _) -> {
			if (method.getName().equals("getType")) return before.getMaterial();
			throw new UnsupportedOperationException(method.toString());
		});
		BlockPlaceEvent event = new BlockPlaceEvent(place, replaced, against, item, player, true, hand);
		platform.fire(event);
		if (event.isCancelled()) place.setBlockData(before);
		return !event.isCancelled();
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
	public float blastResistance(Material block) {
		return tough.contains(block) ? 1200 : 3;
	}

	@Override
	public boolean canBePushed(Material block) {
		return !tough.contains(block);
	}

	@Override
	public void pick(PlayerPickBlockEvent event, ItemStack item) {
		picked.add(item);
	}
}
