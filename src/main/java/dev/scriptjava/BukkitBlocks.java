package dev.scriptjava;

import io.papermc.paper.block.TileStateInventoryHolder;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import io.papermc.paper.event.player.PlayerPickBlockEvent;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.GameMode;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Nameable;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.RegionAccessor;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.SoundGroup;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Campfire;
import org.bukkit.block.PistonMoveReaction;
import org.bukkit.block.Skull;
import org.bukkit.block.TileState;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.data.type.Bell;
import org.bukkit.block.data.type.CaveVinesPlant;
import org.bukkit.block.data.type.Jukebox;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.block.data.type.Snow;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.loot.Lootable;
import org.bukkit.util.BoundingBox;

/** What own blocks need from a real server. */
final class BukkitBlocks implements OwnBlocks.Game {
	private static final NamespacedKey SPEED = new NamespacedKey(Marks.NAMESPACE, "break_speed");
	/** The attribute can't be more than this. */
	private static final double MOST_SPEED = 1024;
	/** Breaking takes so many times longer with the right tool, and with a wrong one. */
	private static final double RIGHT = 30;
	private static final double WRONG = 100;
	private static final int HOTBAR = 9;
	/** Nobody can eat more. */
	private static final int FULL = 20;

	/** They can do something, but not with what these blocks look like in a hand. */
	private static final Set<Material> QUIET = EnumSet.of(Material.REDSTONE_ORE, Material.DEEPSLATE_REDSTONE_ORE, Material.TNT, Material.PUMPKIN,
			Material.BEEHIVE, Material.BEE_NEST, Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.CAULDRON, Material.WATER_CAULDRON,
			Material.LAVA_CAULDRON, Material.POWDER_SNOW_CAULDRON, Material.VAULT, Material.IRON_DOOR, Material.IRON_TRAPDOOR);
	/** Pistons know these by their names. */
	private static final Set<Material> HEAVY = EnumSet.of(Material.OBSIDIAN, Material.CRYING_OBSIDIAN, Material.RESPAWN_ANCHOR, Material.REINFORCED_DEEPSLATE);

	/** By the text for them, because it takes a while to read that. */
	private final Map<String, BlockData> known = new ConcurrentHashMap<>();

	@Override
	public BlockData data(String kind) {
		return known.computeIfAbsent(kind, Bukkit::createBlockData).clone();
	}

	@Override
	public BlockData data(Material block, BlockFace front) {
		BlockData data = block.createBlockData();
		// The other ones fall off when there's no tree.
		if (data instanceof Leaves leaves) leaves.setPersistent(true);
		// A sign looks to where it's turned to, and a head to the other side.
		if (data instanceof Rotatable turned) turned.setRotation(block.name().endsWith("HEAD") || block.name().endsWith("SKULL") ? front.getOppositeFace() : front);
		if (front != BlockFace.NORTH && data instanceof Directional turned && turned.getFaces().contains(front)) turned.setFacing(front);
		return data;
	}

	/** It's in config/paper-global.yml, and this changes it until the server stops. */
	@Override
	public void keepKinds() throws ReflectiveOperationException {
		Class<?> settings = Class.forName("io.papermc.paper.configuration.GlobalConfiguration");
		Object updates = settings.getField("blockUpdates").get(settings.getMethod("get").invoke(null));
		updates.getClass().getField("disableMushroomBlockUpdates").setBoolean(updates, true);
	}

	@Override
	public boolean isBlock(Material material) {
		return material.isBlock() && !material.isAir();
	}

	@Override
	public boolean isSimple(Material block) {
		return !Tag.BEDS.isTagged(block) && !Tag.SHULKER_BOXES.isTagged(block) && !Tag.BEEHIVES.isTagged(block) && !Spot.isTwoHigh(block.createBlockData());
	}

	@Override
	public void dress(RegionAccessor where, int x, int y, int z, ItemStack item) {
		BlockState block = where.getBlockState(x, y, z);
		Component name = item.getData(DataComponentTypes.CUSTOM_NAME);
		ResolvableProfile skin = item.getData(DataComponentTypes.PROFILE);
		switch (block) {
			case Nameable named -> named.customName(name);
			case Skull head -> {
				head.customName(name);
				if (skin != null) head.setProfile(skin);
			}
			default -> {
				return;
			}
		}
		if (where instanceof LimitedRegion region) region.setBlockState(x, y, z, block);
		else block.update(false, false);
	}

	/** Some have more than one height, like a hopper. */
	@Override
	public boolean isTop(Block block, double height) {
		return block.getCollisionShape().getBoundingBoxes().stream().anyMatch(box -> Math.abs(block.getY() + box.getMaxY() - height) < 0.0001);
	}

	@Override
	public Block target(Player player) {
		return player.getTargetBlockExact((int) Math.ceil(player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE).getValue()) + 1);
	}

	/** Without what's the same for all blocks, like potions. */
	@Override
	public double breakSpeed(Player player, Material block) {
		double hardness = block.getHardness();
		if (hardness < 0) return 0;
		double speed = block.createBlockData().getDestroySpeed(tool(player));
		if (speed > 1) speed += player.getAttribute(Attribute.MINING_EFFICIENCY).getValue();
		return speed / hardness / (hasRightTool(player, block) ? RIGHT : WRONG);
	}

	private static ItemStack tool(Player player) {
		return player.getInventory().getItemInMainHand();
	}

	@Override
	public void changeSpeed(Player player, double times) {
		AttributeInstance speed = player.getAttribute(Attribute.BLOCK_BREAK_SPEED);
		AttributeModifier before = speed.getModifier(SPEED);
		double change = Math.min(times, MOST_SPEED) - 1;
		if (change == (before == null ? 0 : before.getAmount())) return;
		if (before != null) speed.removeModifier(SPEED);
		if (change != 0) speed.addTransientModifier(new AttributeModifier(SPEED, change, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
	}

	@Override
	public boolean hasRightTool(Player player, Material block) {
		return block.createBlockData().isPreferredTool(tool(player));
	}

	@Override
	public boolean hasSilkTouch(Player player) {
		return tool(player).containsEnchantment(Enchantment.SILK_TOUCH);
	}

	@Override
	public int fortune(Player player) {
		return tool(player).getEnchantmentLevel(Enchantment.FORTUNE);
	}

	@Override
	public boolean reacts(Player player, Block clicked, BlockFace side) {
		Material type = clicked.getType();
		String name = type.name();
		if (!type.asBlockType().isInteractable() || QUIET.contains(type) || name.endsWith("_STAIRS") || name.endsWith("_FENCE") || name.endsWith("CANDLE")) return false;
		if (name.endsWith("CAKE")) return player.getFoodLevel() < FULL;
		return switch (clicked.getBlockData()) {
			case Bell _ -> side.getModY() == 0;
			case Directional shelf when name.endsWith("SHELF") -> side == shelf.getFacing();
			case CaveVinesPlant vines -> vines.hasBerries();
			case Jukebox jukebox -> jukebox.hasRecord();
			case RespawnAnchor anchor -> anchor.getCharges() > 0;
			case Levelled composter when type == Material.COMPOSTER -> composter.getLevel() == composter.getMaximumLevel();
			case Ageable bush when type == Material.SWEET_BERRY_BUSH -> bush.getAge() > 1;
			default -> true;
		};
	}

	/** Grass, water and the like. Snow only when it's thin. */
	@Override
	public boolean isReplaceable(Block block) {
		return block.isReplaceable() && !(block.getBlockData() instanceof Snow snow && snow.getLayers() > 1);
	}

	@Override
	public boolean place(Player player, Block place, Block against, BlockData block, ItemStack item, EquipmentSlot hand) {
		if (player.getGameMode() == GameMode.ADVENTURE || !isFree(place)) return false;
		BlockState before = place.getState();
		place.setBlockData(block, false);
		BlockPlaceEvent event = new BlockPlaceEvent(place, before, against, item, player, true, hand);
		boolean stays = event.callEvent() && event.canBuild();
		// When a script turned it into something else already, that's how it should be.
		if (stays && !place.getBlockData().equals(block)) return true;
		// The blocks next to it only hear about it when it really stays.
		before.update(true, false);
		if (stays) place.setBlockData(block);
		return stays;
	}

	private boolean isFree(Block place) {
		World world = place.getWorld();
		boolean isInWorld = place.getY() >= world.getMinHeight() && place.getY() < world.getMaxHeight() && world.getWorldBorder().isInside(place.getLocation());
		return isInWorld && isReplaceable(place) && world.getNearbyEntities(BoundingBox.of(place), BukkitBlocks::isInTheWay).isEmpty();
	}

	/** The same ones as for the blocks of Minecraft. Things that lie around don't matter. */
	private static boolean isInTheWay(Entity entity) {
		return switch (entity) {
			case Player player -> player.getGameMode() != GameMode.SPECTATOR;
			case ArmorStand stand -> !stand.isMarker();
			case LivingEntity _, Vehicle _, TNTPrimed _, FallingBlock _, EnderCrystal _ -> true;
			default -> false;
		};
	}

	@Override
	public void playSound(Block at, Material like, boolean isNew) {
		SoundGroup sounds = like.createBlockData().getSoundGroup();
		Sound sound = isNew ? sounds.getPlaceSound() : sounds.getBreakSound();
		// When it breaks, everyone hears a mushroom block anyway. Who breaks a barrier hears nothing.
		if (!isNew && at.getType() != Material.BARRIER && sound.equals(at.getBlockData().getSoundGroup().getBreakSound())) return;
		Location middle = at.getLocation().toCenterLocation();
		middle.getWorld().playSound(middle, sound, SoundCategory.BLOCKS, (sounds.getVolume() + 1) / 2, sounds.getPitch() * 0.8f);
	}

	@Override
	public void crumble(Block at, ItemStack item) {
		at.getWorld().spawnParticle(Particle.ITEM, at.getLocation().toCenterLocation(), 30, 0.25, 0.25, 0.25, 0.05, item);
	}

	@Override
	public void drop(Block at, ItemStack item) {
		if (hasDrops(at)) at.getWorld().dropItemNaturally(at.getLocation().toCenterLocation(), item);
	}

	private static boolean hasDrops(Block at) {
		return at.getWorld().getGameRuleValue(GameRules.BLOCK_DROPS);
	}

	/** The server does it when someone looks into it. */
	@Override
	public void fill(Block block) {
		if (block.getState(false) instanceof TileStateInventoryHolder box && box instanceof Lootable chest && chest.hasLootTable()) box.getSnapshotInventory().getItem(0);
	}

	@Override
	public void changeDrops(BlockDropItemEvent event, List<ItemStack> drops) {
		Block block = event.getBlock();
		List<ItemStack> inside = inside(event.getBlockState());
		event.getItems().removeIf(item -> item.getLocation().getBlock().equals(block) && !take(inside, item.getItemStack()));
		if (!hasDrops(block)) return;
		for (ItemStack drop : drops) {
			// The same places as with dropItemNaturally.
			Location place = block.getLocation().toCenterLocation().add(Script.random(-0.25, 0.25), Script.random(-0.25, 0.25) - 0.125, Script.random(-0.25, 0.25));
			Item item = block.getWorld().createEntity(place, Item.class);
			item.setItemStack(drop);
			event.getItems().add(item);
		}
	}

	/** What someone put into a block. */
	private static List<ItemStack> inside(BlockState block) {
		Stream<ItemStack> things = switch (block) {
			case TileStateInventoryHolder box -> Stream.of(box.getSnapshotInventory().getContents());
			case Campfire fire -> IntStream.range(0, fire.getSize()).mapToObj(fire::getItem);
			default -> Stream.empty();
		};
		return things.filter(item -> item != null && !item.isEmpty()).map(ItemStack::clone).toList();
	}

	/**
	 * Takes something out of what was inside.
	 *
	 * @param part many of the same thing fall out in more than one stack
	 * @return whether it was in there
	 */
	private static boolean take(List<ItemStack> inside, ItemStack part) {
		for (ItemStack stack : inside) {
			if (stack.getAmount() < part.getAmount() || !stack.isSimilar(part)) continue;
			stack.subtract(part.getAmount());
			return true;
		}
		return false;
	}

	@Override
	public float blastResistance(Material block) {
		return block.getBlastResistance();
	}

	/** They also can't move what has something inside, like a chest. */
	@Override
	public boolean canBePushed(Material block) {
		BlockData data = block.createBlockData();
		return block.getHardness() >= 0 && !HEAVY.contains(block) && data.getPistonMoveReaction() != PistonMoveReaction.BLOCK
				&& !(data.createBlockState() instanceof TileState);
	}

	@Override
	public void find(Chunk chunk, Set<String> kinds, BiConsumer<Block, String> code) {
		// Most parts of a world have none, and this says so quickly. It can also be one that was there before.
		if (kinds.stream().map(this::data).noneMatch(chunk::contains)) return;
		int bottom = chunk.getWorld().getMinHeight();
		ChunkSnapshot blocks = chunk.getChunkSnapshot(false, false, false);
		for (int i = 0; i < (chunk.getWorld().getMaxHeight() - bottom) / 16; i++) {
			if (blocks.isSectionEmpty(i)) continue;
			for (int y = bottom + i * 16; y < bottom + i * 16 + 16; y++) {
				for (int x = 0; x < 16; x++) {
					for (int z = 0; z < 16; z++) {
						if (!OwnBlocks.isMushroom(blocks.getBlockType(x, y, z))) continue;
						String kind = blocks.getBlockData(x, y, z).getAsString();
						if (kinds.contains(kind)) code.accept(chunk.getBlock(x, y, z), kind);
					}
				}
			}
		}
	}

	@Override
	public boolean isAwake(Block block) {
		return block.getChunk().getLoadLevel() == Chunk.LoadLevel.ENTITY_TICKING;
	}

	@Override
	public boolean letsLightThrough(Block block) {
		return !block.getType().isOccluding();
	}

	@Override
	public void pick(PlayerPickBlockEvent event, ItemStack item) {
		Player player = event.getPlayer();
		PlayerInventory inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getStorageContents().length; slot++) {
			if (!item.isSimilar(inventory.getItem(slot))) continue;
			event.setSourceSlot(slot);
			if (slot < HOTBAR) event.setTargetSlot(slot);
			return;
		}
		// The server would take a mushroom block.
		event.setCancelled(true);
		if (player.getGameMode() != GameMode.CREATIVE) return;
		ItemStack before = inventory.getItem(event.getTargetSlot());
		inventory.setItem(event.getTargetSlot(), item);
		if (before != null) inventory.addItem(before);
		inventory.setHeldItemSlot(event.getTargetSlot());
	}
}
