package dev.scriptjava;

import dev.scriptjava.BlockKinds.Look;
import dev.scriptjava.PlacedBlocks.Clock;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;

/**
 * A block of your own. Make one with a picture from the folder plugins/script.java/pack, and chain what's special about it:
 * {@code customBlock("ruby_ore", "ruby_ore.png", "<red>Ruby ore").like(Material.DIAMOND_ORE).drops(ruby).xp(3, 7)}.
 *
 * <p>Minecraft can't have new blocks. So for the server it's a kind of giant mushroom block that nothing else uses, and the
 * resource pack says what that one looks like. With a 3D model it's a barrier, and players see an item in the same place.
 *
 * <p>It can also be a normal block that's something special: {@code customBlock("fast_hopper", item(Material.HOPPER, "<gold>Fast
 * hopper"))}.
 */
public final class ScriptBlock {
	/** What it's like when nobody says anything. Players always hear wood when they walk on it. */
	private static final Material USUAL = Material.OAK_PLANKS;
	/** Nobody can place or eat this one, and no villager wants it. It's in no recipe, because the game shows those to who gets one. */
	private static final Material ITEM = Material.TRIAL_KEY;
	private static final int MOST_LIGHT = 15;
	/** So often it looks whether its light is still there. */
	private static final int SHINE_TICKS = 20;

	final ScriptRuntime script;
	final String name;
	private final ItemStack item;
	/** What it is when it's a normal block of Minecraft that's something special. Otherwise null. */
	final Material normal;
	private Look look;
	/** What Minecraft has for it, or null when that isn't clear yet. */
	volatile List<String> kinds;
	/** Where the script made it, for errors that only show later. */
	private final StackTraceElement[] place = new Throwable().getStackTrace();
	/** While its code runs. When that breaks more of them, it doesn't run again. */
	private boolean busy;

	/** Only one with a 3D model can be something else. */
	boolean isSolid = true;
	Material like = USUAL;
	/** Null for the block itself. */
	List<ItemStack> drops;
	int leastXp;
	int mostXp;
	/** From 1 to 15, and 0 for none. */
	int light;
	/** What it does by itself. */
	final List<Clock> clocks = new CopyOnWriteArrayList<>();

	/** Null for what it doesn't do. */
	PlayerTwoThingsCallback<Block, PlayerInteractEvent> click;
	PlayerTwoThingsCallback<Block, BlockPlaceEvent> placed;
	PlayerTwoThingsCallback<Block, BlockBreakEvent> broken;
	PlayerThingCallback<Block> step;

	/** @param title null to make one from the name */
	ScriptBlock(ScriptRuntime script, String name, String picture, String title, String... lore) {
		this.script = script;
		this.name = Marks.key(name, "a block", "ruby_ore");
		normal = null;
		PackFolder.current.checkForBlock(picture);
		look = new Look(picture, null, null, null);
		item = item(script.platform(), this.name, title == null ? title(this.name) : title, lore);
		mark();
	}

	/** For a normal block that's something special. */
	ScriptBlock(ScriptRuntime script, String name, ItemStack item) {
		this.script = script;
		this.name = Marks.key(name, "a block", "fast_hopper");
		normal = item.getType();
		String problem = script.platform().blocks().problem(normal);
		if (problem != null) throw new IllegalArgumentException(problem);
		like = normal;
		look = new Look(null, null, null, null);
		kinds = List.of();
		this.item = item.asOne();
		mark();
	}

	private void mark() {
		item.editPersistentDataContainer(data -> script.platform().blocks().all.mark(data, name));
	}

	boolean isNormal() {
		return normal != null;
	}

	/** Whether others look the same to the server, so that the world has to remember which ones are these. */
	boolean isRemembered() {
		return isNormal() || look.isModel();
	}

	/** Why it's more than block data, like "has a 3D model". */
	String more() {
		return isNormal() ? "is something special" : "has a 3D model";
	}

	/** An item that looks like the block with this name. */
	static ItemStack item(Platform platform, String name, String title, String... lore) {
		ItemStack item = platform.item(ITEM, title, lore);
		item.editMeta(meta -> meta.setItemModel(new NamespacedKey(Marks.NAMESPACE, "block/" + name)));
		return item;
	}

	/** "ruby_ore" is "Ruby ore". */
	private static String title(String name) {
		String words = name.replaceAll("[_-]+", " ").strip();
		return words.isEmpty() ? name : words.substring(0, 1).toUpperCase(Locale.ROOT) + words.substring(1);
	}

	private void checkForPictures() {
		if (isNormal()) {
			throw new IllegalStateException("The block '" + name + "' is a normal one, so it looks like always. For your own pictures, write customBlock(\"" + name + "\", \"picture.png\").");
		}
	}

	private String checked(String picture) {
		checkForPictures();
		if (look.isModel()) throw new IllegalStateException("The block '" + name + "' has a 3D model, so it can't have a picture for only one side.");
		if (Look.isModel(picture)) throw new IllegalArgumentException(picture + " is a 3D model, and that's always the whole block. Say it in customBlock.");
		PackFolder.current.checkForBlock(picture);
		return picture;
	}

	Look look() {
		return look;
	}

	private ScriptBlock look(Look look) {
		this.look = look;
		kinds = null;
		return this;
	}

	/** Another picture for the top, and for the bottom too when you don't say that one: {@code top("log_top.png")}. */
	public ScriptBlock top(String picture) {
		return look(new Look(look.side(), checked(picture), look.bottom(), look.front(), look.isTurned()));
	}

	/** Another picture for the bottom. */
	public ScriptBlock bottom(String picture) {
		return look(new Look(look.side(), look.top(), checked(picture), look.front(), look.isTurned()));
	}

	/** Another picture for the front, like a furnace has one. Who places it sees that side. */
	public ScriptBlock front(String picture) {
		Look now = new Look(look.side(), look.top(), look.bottom(), checked(picture), look.isTurned());
		return look(checked(now));
	}

	/**
	 * Turns the picture of each one in the world another way, like Minecraft does it with grass. So a big ground of them doesn't
	 * look like tiles.
	 */
	public ScriptBlock turned() {
		checkForPictures();
		return look(checked(new Look(look.side(), look.top(), look.bottom(), look.front(), true)));
	}

	private Look checked(Look look) {
		if (look.isTurned() && look.turns() != 1) {
			throw new IllegalStateException("The block '" + name + "' has a " + (look.isModel() ? "3D model" : "front") + ", so it can't be turned() too.");
		}
		return look;
	}

	/**
	 * Which block of Minecraft it behaves like: {@code like(Material.DIAMOND_ORE)}. That's for how long it takes to break it, the
	 * tool for it, its sounds, and what explosions and pistons do to it. When you don't say it, it's like wood, and a normal block is
	 * like it always is. One with a 3D model always breaks with one click, and explosions and pistons do nothing to it.
	 */
	public ScriptBlock like(Material block) {
		if (!script.platform().blocks().isBlock(block)) throw new IllegalArgumentException("Material." + block + " isn't a block.");
		like = block;
		return this;
	}

	/**
	 * Lets players walk through it, like through a flower: {@code customBlock("fern", "fern.json").solid(false)}. That's only for one
	 * with a 3D model.
	 */
	public ScriptBlock solid(boolean solid) {
		if (!look.isModel()) throw new IllegalStateException("The block '" + name + "' has no 3D model, so it's always solid.");
		isSolid = solid;
		return this;
	}

	/**
	 * What falls out when someone breaks it: {@code drops(ItemStack.of(Material.DIAMOND, 2))}. Without anything in there, that's
	 * nothing. When you don't say it, it's the block itself, and that's also what someone with Silk Touch gets.
	 */
	public ScriptBlock drops(ItemStack... items) {
		drops = Stream.of(items).map(ItemStack::clone).toList();
		return this;
	}

	/** How much XP it gives when someone breaks it. */
	public ScriptBlock xp(int amount) {
		return xp(amount, amount);
	}

	/** Like the other one, with a random amount: {@code xp(3, 7)}. */
	public ScriptBlock xp(int least, int most) {
		if (least < 0 || most < least) throw new IllegalArgumentException("It can't be from " + least + " to " + most + ". Write the lower number first.");
		leastXp = least;
		mostXp = most;
		return this;
	}

	/**
	 * Lets it shine, with a number from 1 to 15: {@code light(14)} is as bright as a torch. The light comes from invisible blocks
	 * on its sides, so at least one of them has to be free.
	 */
	public ScriptBlock light(int level) {
		if (level < 0 || level > MOST_LIGHT) throw new IllegalArgumentException("Its light can't be " + level + ". Use a number from 1 to " + MOST_LIGHT + ".");
		light = level;
		clocks.removeIf(Clock::isQuiet);
		if (level > 0) clocks.add(new Clock(SHINE_TICKS, true, lamp -> script.platform().blocks().lights.shine(lamp, false)));
		return this;
	}

	/**
	 * Runs again and again for each one in the world, as long as a player isn't too far away: {@code every(minutes(10), block ->
	 * ripe.place(block))}. The time starts when someone places it.
	 */
	public ScriptBlock every(long ticks, ThingCallback<Block> code) {
		clocks.add(new Clock(ticks, false, block -> run(() -> code.run(block))));
		return this;
	}

	/** Runs when a player right clicks it. While they sneak, they can still place other blocks on it. */
	public ScriptBlock onClick(PlayerCallback code) {
		return onClick((player, _, _) -> code.run(player));
	}

	/** Like the other one, for code that wants to know which one it was: {@code (player, block) -> block.setType(Material.AIR)}. */
	public ScriptBlock onClick(PlayerThingCallback<Block> code) {
		return onClick((player, block, _) -> code.run(player, block));
	}

	/** Like the other one, for code that wants to know more: {@code (player, block, event) -> ... event.getItem() ...}. */
	public ScriptBlock onClick(PlayerTwoThingsCallback<Block, PlayerInteractEvent> code) {
		click = code;
		return this;
	}

	/** Runs when a player places it: {@code (player, block) -> vars(block).set("owner", player.getName())}. */
	public ScriptBlock onPlace(PlayerThingCallback<Block> code) {
		return onPlace((player, block, _) -> code.run(player, block));
	}

	/** Like the other one. With {@code event.setCancelled(true)} it isn't placed. */
	public ScriptBlock onPlace(PlayerTwoThingsCallback<Block, BlockPlaceEvent> code) {
		placed = code;
		return this;
	}

	/** Runs when a player breaks it. Blocks that the code breaks itself don't count. */
	public ScriptBlock onBreak(PlayerThingCallback<Block> code) {
		return onBreak((player, block, _) -> code.run(player, block));
	}

	/** Like the other one. With {@code event.setCancelled(true)} it stays, and with {@code event.setDropItems(false)} nothing falls out. */
	public ScriptBlock onBreak(PlayerTwoThingsCallback<Block, BlockBreakEvent> code) {
		broken = code;
		return this;
	}

	/** Runs every time a player steps or lands on it: {@code player -> player.setVelocity(new Vector(0, 1.5, 0))}. */
	public ScriptBlock onStep(PlayerCallback code) {
		return onStep((player, _) -> code.run(player));
	}

	/** Like the other one, for code that wants to know which one it was. */
	public ScriptBlock onStep(PlayerThingCallback<Block> code) {
		step = code;
		script.platform().blocks().listenToSteps();
		return this;
	}

	/** A new one, to give to someone: {@code player.give(ore.item())}. */
	public ItemStack item() {
		return item.clone();
	}

	/** Some new ones: {@code player.give(ore.item(64))}. */
	public ItemStack item(int amount) {
		ItemStack items = item();
		items.setAmount(amount);
		return items;
	}

	/** Whether a block in the world is one of these: {@code ore.is(event.getBlock())}. */
	public boolean is(Block block) {
		ScriptBlock found = script.platform().blocks().at(block);
		return found != null && found.name.equals(name);
	}

	/** Whether an item is one of these. */
	public boolean is(ItemStack item) {
		ScriptBlock found = script.platform().blocks().of(item);
		return found != null && found.name.equals(name);
	}

	/** Puts one there: {@code ore.place(player.getLocation())}. */
	public void place(Location place) {
		place(place.getBlock());
	}

	/** Turns a block in the world into one of these. When it has a front, that one looks to the north. */
	public void place(Block block) {
		place(block, BlockFace.NORTH);
	}

	/** Like the other one, and its front looks to this side: {@code oven.place(block, BlockFace.EAST)}. */
	public void place(Block block, BlockFace front) {
		script.platform().blocks().put(this, block, front);
	}

	/**
	 * For everything else that wants to know a block, like {@code setBlockData}. When it has a front, that one looks to the
	 * north. One with a 3D model has no data, and a normal one that's something special neither.
	 */
	public BlockData data() {
		return data(BlockFace.NORTH);
	}

	/** Like the other one, for a block with a front that looks to another side: {@code data(BlockFace.EAST)}. */
	public BlockData data(BlockFace front) {
		return script.platform().blocks().data(this, front);
	}

	/** Runs some of its code, unless that's what's happening already. */
	void run(TaskCallback code) {
		if (busy) return;
		busy = true;
		try {
			script.run(name, code);
		} finally {
			busy = false;
		}
	}

	/** Points at the line where the script made it. */
	IllegalStateException mistake(String text) {
		IllegalStateException mistake = new IllegalStateException(text);
		mistake.setStackTrace(place);
		return mistake;
	}
}
