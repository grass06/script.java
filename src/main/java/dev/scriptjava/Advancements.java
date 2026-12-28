package dev.scriptjava;

import dev.scriptjava.AdvancementTree.Node;
import io.papermc.paper.advancement.AdvancementDisplay;
import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

/**
 * The advancements of all scripts, and what the games of players know about them. The server itself never hears of them: it can't
 * forget one again, and a script that reloads needs that.
 */
final class Advancements {
	/**
	 * One of them, the way a player sees it.
	 *
	 * @param before the name of the one with a line to it, or null
	 * @param background what's behind its tab, or null when it isn't the first one there
	 * @param steps how many the game counts
	 * @param column in icons, like the row
	 */
	record Look(String name, String before, ItemStack icon, Component title, Component text, AdvancementDisplay.Frame frame,
			String background, int steps, double column, double row) {}

	/** What needs a real server. All of it can fail when that one is too different. */
	interface Sender {
		/** Makes what the game wants to have. It's the same for everyone who sees the same. */
		Object prepare(Look look) throws ReflectiveOperationException;

		/**
		 * @param added what {@link #prepare} made
		 * @param removed the names of the ones that go, together with everything that comes after them
		 * @param progress how many steps are done, for what {@link #prepare} made
		 * @param hasToasts whether the ones that are done show a toast
		 */
		void send(Player to, List<Object> added, List<String> removed, Map<Object, Integer> progress, boolean hasToasts) throws ReflectiveOperationException;

		/** Says something in the chat, when the world where the player is allows that for advancements. */
		void tellEveryone(Player player, Component message);
	}

	/** What the game of one player knows. */
	private static final class Screen {
		/** What {@link Sender#prepare} made. */
		Map<Node, Object> shown = new LinkedHashMap<>();
		/** The names of the ones where the player got further, and of the ones that are new. */
		final Set<String> changed = new LinkedHashSet<>();
		final Set<String> done = new LinkedHashSet<>();
		/** Whether others are visible now. */
		boolean isOld = true;
		boolean isReady;
	}

	/** In the first tick of a player, the server sends its own advancements, and that takes away all others. */
	private static final int READY_TICKS = 2;
	/** The game can show "57/100". With a lot more steps than this, it would have too much to count. */
	private static final int MOST_STEPS = 10_000;
	private static final int PERCENT = 100;

	/** The ones of this server, because scripts can also ask for one in static methods. */
	static volatile Advancements current;

	final Marks<ScriptAdvancement> all = new Marks<>("advancement");
	private final Platform platform;
	private final Sender sender;
	private final Map<Player, Screen> screens = new HashMap<>();
	private AdvancementTree tree = new AdvancementTree(List.of());
	/** For everyone who sees the same, by where it is. */
	private final Map<Node, Object> prepared = new HashMap<>();
	private boolean isListening;
	private boolean isRefreshing;
	private boolean isSending;
	private boolean isBroken;

	Advancements(Platform platform, Sender sender) {
		this.platform = platform;
		this.sender = sender;
	}

	void add(ScriptAdvancement advancement) {
		all.add(advancement.script, advancement.name, advancement);
		if (!isListening) listen();
		refresh();
	}

	void removeAll(ScriptRuntime script) {
		all.removeAll(script);
		refresh();
	}

	private void listen() {
		isListening = true;
		Listener listener = new Listener() {};
		// Scripts can already give one to someone who joins.
		platform.listen(listener, PlayerJoinEvent.class, EventPriority.LOWEST, event -> start(event.getPlayer()));
		platform.listen(listener, PlayerQuitEvent.class, EventPriority.MONITOR, event -> screens.remove(event.getPlayer()));
		// Then the server sends its own ones again.
		platform.listen(listener, ServerResourcesReloadedEvent.class, EventPriority.MONITOR, _ -> platform.players().forEach(this::start));
		platform.players().forEach(this::start);
	}

	/** Sends everything, as soon as that works. */
	private void start(Player player) {
		Screen screen = new Screen();
		screens.put(player, screen);
		platform.runLater(READY_TICKS, () -> {
			if (screens.get(player) != screen) return;
			screen.isReady = true;
			send(player, screen);
		});
	}

	/** After a script changed something. Mostly that's not all yet, so it waits a moment. */
	void refresh() {
		if (isRefreshing) return;
		isRefreshing = true;
		platform.runLater(1, () -> {
			isRefreshing = false;
			refreshNow();
		});
	}

	void refreshNow() {
		Set<String> told = tree.problems.keySet();
		tree = new AdvancementTree(all.things());
		prepared.clear();
		tree.problems.forEach((problem, script) -> {
			if (!told.contains(problem)) script.log(problem);
		});
		screens.values().forEach(screen -> screen.isOld = true);
		sendAll();
	}

	/**
	 * When a player got further, or lost it again.
	 *
	 * @param wasDone whether some can be hidden again
	 */
	void changed(Player player, ScriptAdvancement advancement, boolean wasDone) {
		Screen screen = screens.get(player);
		if (screen == null) return;
		screen.done.remove(advancement.name);
		screen.changed.add(advancement.name);
		screen.isOld |= wasDone;
		sendSoon();
	}

	/** When a player just did the last step. */
	void done(Player player, ScriptAdvancement advancement) {
		Screen screen = screens.get(player);
		if (screen == null) return;
		screen.changed.remove(advancement.name);
		screen.done.add(advancement.name);
		screen.isOld = true;
		sendSoon();
	}

	/** At the end of the tick, because there can be more in it. */
	private void sendSoon() {
		if (isSending) return;
		isSending = true;
		platform.runLater(0, () -> {
			isSending = false;
			sendAll();
		});
	}

	private void sendAll() {
		for (Player player : platform.players()) {
			Screen screen = screens.get(player);
			if (screen != null && screen.isReady) send(player, screen);
		}
	}

	/** Sends what's different from what the player's game knows. */
	private void send(Player player, Screen screen) {
		List<Object> added = new ArrayList<>();
		List<String> removed = new ArrayList<>();
		Map<Object, Integer> progress = new IdentityHashMap<>();
		if (screen.isOld) {
			screen.isOld = false;
			Map<Node, Object> before = screen.shown;
			screen.shown = new LinkedHashMap<>();
			for (Node node : tree.visible(advancement -> advancement.isDone(player))) {
				Object known = before.remove(node);
				Object look = known == null ? prepare(node, player) : known;
				if (look == null || node.before != null && !screen.shown.containsKey(node.before)) continue;
				screen.shown.put(node, look);
				if (known != null) continue;
				added.add(look);
				progress.put(look, stepsDone(node.advancement, player));
			}
			for (Node node : before.keySet()) if (!before.containsKey(node.before)) removed.add(node.advancement.name);
		}
		addProgress(player, screen, screen.changed, progress);
		Map<Object, Integer> done = new IdentityHashMap<>();
		addProgress(player, screen, screen.done, done);
		if (!added.isEmpty() || !removed.isEmpty() || !progress.isEmpty()) send(player, added, removed, progress, false);
		if (!done.isEmpty()) send(player, List.of(), List.of(), done, true);
	}

	private void addProgress(Player player, Screen screen, Set<String> names, Map<Object, Integer> progress) {
		for (String name : names) {
			Node node = tree.named(name);
			Object look = screen.shown.get(node);
			if (look != null) progress.put(look, stepsDone(node.advancement, player));
		}
		names.clear();
	}

	private void send(Player to, List<Object> added, List<String> removed, Map<Object, Integer> progress, boolean hasToasts) {
		try {
			sender.send(to, added, removed, progress, hasToasts);
		} catch (ReflectiveOperationException | LinkageError e) {
			broken(e);
		}
	}

	/** Null when it doesn't work on this server. */
	private Object prepare(Node node, Player player) {
		Object known = prepared.get(node);
		if (known != null) return known;
		ScriptAdvancement of = node.advancement;
		Look look = new Look(of.name, node.before == null ? null : node.before.advancement.name, of.icon, Script.textFor(player, of.title),
				Script.textFor(player, of.text), of.frame, node.before == null ? of.background : null, stepsShown(of), node.column, node.row);
		try {
			Object made = sender.prepare(look);
			if (!Placeholders.areIn(of.title + of.text)) prepared.put(node, made);
			return made;
		} catch (ReflectiveOperationException | LinkageError e) {
			broken(e);
			return null;
		}
	}

	private void broken(Throwable error) {
		if (!isBroken) platform.log(Level.WARNING, "Players can't see the advancements of scripts on this server, but everything else about them works: "
				+ (error instanceof InvocationTargetException ? error.getCause() : error), null);
		isBroken = true;
	}

	/** How many steps the game counts. */
	private static int stepsShown(ScriptAdvancement advancement) {
		return advancement.needed > MOST_STEPS ? PERCENT : Math.max(1, advancement.needed);
	}

	private static int stepsDone(ScriptAdvancement advancement, Player player) {
		int all = stepsShown(advancement);
		if (advancement.isDone(player)) return all;
		// It can be more, when the script needs less now than before.
		long count = Math.min(advancement.count(player), advancement.needed - 1);
		return (int) (all == PERCENT ? count * PERCENT / advancement.needed : count);
	}

	/** Says that a player got one, like the game does it. */
	void tellEveryone(Player player, ScriptAdvancement advancement) {
		TextColor color = advancement.frame.color();
		Component title = Script.textFor(player, advancement.title);
		Component about = Component.text().color(color).append(title).appendNewline().append(Script.textFor(player, advancement.text)).build();
		sender.tellEveryone(player, Component.translatable("chat.type.advancement." + advancement.frame.name().toLowerCase(Locale.ROOT),
				player.teamDisplayName(), Component.translatable("chat.square_brackets", color, title.hoverEvent(about))));
	}
}
