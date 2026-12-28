package dev.scriptjava;

import io.papermc.paper.advancement.AdvancementDisplay;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Your own advancement, in a tab next to Minecraft's own ones. Chain what it's like: {@code customAdvancement("miner",
 * Material.IRON_PICKAXE, "Miner", "Break 100 stones").needs(100)}. Then use {@code miner.add(player, 1)} for each stone. Players
 * keep what they did when the script reloads, and after a restart.
 */
public final class ScriptAdvancement {
	static final String USUAL_BACKGROUND = "minecraft:gui/advancements/backgrounds/stone";
	/** The variable of a player that has the number of steps. When all are done, it's true. */
	private static final String VARIABLE = "advancements.";

	final ScriptRuntime script;
	final String name;
	final ItemStack icon;
	final String title;
	final String text;
	/** The name of the one before it. Null when it's the first one in its tab. */
	String before;
	int needed = 1;
	AdvancementDisplay.Frame frame = AdvancementDisplay.Frame.TASK;
	String background = USUAL_BACKGROUND;
	boolean isHidden;
	private boolean isQuiet;
	private PlayerCallback done;

	ScriptAdvancement(ScriptRuntime script, String name, ItemStack icon, String title, String text) {
		if (icon.isEmpty()) throw new IllegalArgumentException("An advancement needs an item as its picture, and air isn't one.");
		// When something is wrong with them, the error is where the script made it.
		Script.text(title);
		Script.text(text);
		this.script = script;
		this.name = Marks.key(name, "an advancement", "miner");
		this.icon = icon;
		this.title = title;
		this.text = text;
	}

	/**
	 * Puts it behind another one, with a line between them: {@code .after(miner)}. Without this it's the first one in its own tab,
	 * and that tab has its picture and its title.
	 */
	public ScriptAdvancement after(ScriptAdvancement other) {
		return after(other.name);
	}

	/** Like the other one, for an advancement of another script. */
	public ScriptAdvancement after(String name) {
		before = name.toLowerCase(Locale.ROOT);
		return refresh();
	}

	/**
	 * How many steps it has, for {@link #add}. The game shows how many of them a player did. With 0, everyone has it from the
	 * start, and that's good for the first one in a tab.
	 */
	public ScriptAdvancement needs(int steps) {
		if (steps < 0) throw new IllegalArgumentException("An advancement can't have " + steps + " steps.");
		needed = steps;
		return refresh();
	}

	/**
	 * Gives it another frame: {@code .frame(AdvancementDisplay.Frame.CHALLENGE)} is for the hard ones, and the game plays a sound
	 * for it. {@code AdvancementDisplay.Frame.GOAL} is a round one.
	 */
	public ScriptAdvancement frame(AdvancementDisplay.Frame frame) {
		this.frame = frame;
		return refresh();
	}

	/** Players only see it when they have it. */
	public ScriptAdvancement hidden() {
		isHidden = true;
		return refresh();
	}

	/** Nobody reads in the chat that a player has it now. */
	public ScriptAdvancement quiet() {
		isQuiet = true;
		return this;
	}

	/** Changes what's behind its tab, for the first one in there: {@code .background(Material.DEEPSLATE)}. */
	public ScriptAdvancement background(Material block) {
		if (!block.isBlock()) throw new IllegalArgumentException(block + " isn't a block, so it can't be behind advancements. Use one like Material.DEEPSLATE.");
		background = "minecraft:block/" + pictureOf(block.getKey().getKey());
		return refresh();
	}

	/** Like the other one, with a picture from the folder "pack": {@code .background("stars.png")}. It repeats every 16 pixels. */
	public ScriptAdvancement background(String picture) {
		background = PackFolder.current.texture(picture).asString();
		return refresh();
	}

	/** Not every picture is called like its block. */
	private static String pictureOf(String block) {
		String name = block.replaceFirst("^(?:waxed|infested)_", "").replaceFirst("_wood$", "_log").replaceFirst("_hyphae$", "_stem");
		return switch (name) {
			case "magma_block", "snow_block" -> name.replace("_block", "");
			case "smooth_quartz" -> "quartz_block_bottom";
			case "smooth_sandstone", "smooth_red_sandstone" -> name.replace("smooth_", "") + "_top";
			case "ancient_debris", "barrel", "basalt", "bee_nest", "beehive", "blast_furnace", "bone_block", "crafting_table", "dirt_path",
					"fletching_table", "furnace", "grass_block", "hay_block", "jukebox", "lodestone", "loom", "melon", "muddy_mangrove_roots", "mycelium",
					"ochre_froglight", "pearlescent_froglight", "podzol", "polished_basalt", "pumpkin", "purpur_pillar", "quartz_block",
					"quartz_pillar", "reinforced_deepslate", "sculk_catalyst", "smithing_table", "smoker", "target", "tnt", "verdant_froglight" -> name + "_side";
			default -> name;
		};
	}

	/** Runs when a player did all of it: {@code .onDone(player -> player.give(ItemStack.of(Material.DIAMOND)))}. */
	public ScriptAdvancement onDone(PlayerCallback code) {
		done = code;
		return this;
	}

	/** After {@code load()} it can still change, and players see that. */
	private ScriptAdvancement refresh() {
		advancements().refresh();
		return this;
	}

	private Advancements advancements() {
		return script.platform().advancements();
	}

	/** Gives it to a player, no matter how many steps are left. */
	public void give(Player player) {
		change(newest -> {
			if (!newest.isDone(player)) newest.finish(player);
		});
	}

	/** For the next steps of a player: {@code miner.add(player, 1)}. With the last one they have it. */
	public void add(Player player, double steps) {
		change(newest -> newest.store(player, newest.stepsOf(player) + steps));
	}

	/**
	 * Says how many steps a player did, for things that also get less, like money: {@code rich.set(player, money(player).get())}.
	 * Who has all of them once keeps the advancement.
	 */
	public void set(Player player, double steps) {
		change(newest -> newest.store(player, steps));
	}

	/** Takes it away from a player, and all steps too. */
	public void take(Player player) {
		change(newest -> {
			boolean wasDone = newest.isDone(player);
			Script.vars.of(player).delete(VARIABLE + name);
			newest.advancements().changed(player, newest, wasDone);
		});
	}

	/** How many steps a player did. */
	public int count(OfflinePlayer player) {
		return isDone(player) ? needed : (int) stepsOf(player);
	}

	public boolean isDone(OfflinePlayer player) {
		return needed == 0 || Boolean.TRUE.equals(Script.vars.of(player).get(VARIABLE + name));
	}

	private double stepsOf(OfflinePlayer player) {
		return Script.vars.of(player).get(VARIABLE + name) instanceof Number steps ? steps.doubleValue() : 0;
	}

	/**
	 * Lets the one do it that has this name now, because other scripts can still have one from before a reload. It's always on the
	 * main thread, and the chat isn't.
	 */
	private void change(Consumer<ScriptAdvancement> code) {
		Runnable change = () -> code.accept(Objects.requireNonNullElse(advancements().all.named(name), this));
		if (script.platform().isMainThread()) change.run();
		else script.platform().runSync(change);
	}

	private void store(Player player, double steps) {
		if (isDone(player)) return;
		if (steps >= needed) {
			finish(player);
			return;
		}
		int old = count(player);
		double now = steps > 0 ? steps : 0;
		Script.vars.of(player).set(VARIABLE + name, now == (long) now ? (Object) (long) now : (Object) now);
		if (count(player) != old) advancements().changed(player, this, false);
	}

	private void finish(Player player) {
		Script.vars.of(player).set(VARIABLE + name, true);
		advancements().done(player, this);
		if (!isQuiet) advancements().tellEveryone(player, this);
		if (done != null) script.run(name, () -> done.run(player));
	}
}
