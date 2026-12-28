package dev.scriptjava;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Which advancement comes after which one, and where they are in their tabs. */
final class AdvancementTree {
	/** One of them, and the ones that come after it. */
	static final class Node {
		final ScriptAdvancement advancement;
		/** Null when it's the first one in its tab. */
		final Node before;
		final List<Node> next = new ArrayList<>();
		/** Both in icons, from the top left. */
		final int column;
		double row;

		private Node(ScriptAdvancement advancement, Node before) {
			this.advancement = advancement;
			this.before = before;
			column = before == null ? 0 : before.column + 1;
		}
	}

	private final Map<String, ScriptAdvancement> all = new LinkedHashMap<>();
	private final Map<String, Node> nodes = new HashMap<>();
	/** The first one of each tab. */
	private final List<Node> tabs = new ArrayList<>();
	/** What's wrong, and whose fault it is. */
	final Map<String, ScriptRuntime> problems = new LinkedHashMap<>();

	/** @param all when two have the same name, the last one counts */
	AdvancementTree(List<ScriptAdvancement> all) {
		for (ScriptAdvancement each : all) this.all.put(each.name, each);
		for (ScriptAdvancement each : this.all.values()) place(each, new LinkedHashSet<>());
		for (Node tab : tabs) arrange(tab, 0);
	}

	/** @param waiting the ones that come after this one, and that have no place yet */
	private Node place(ScriptAdvancement advancement, Set<String> waiting) {
		Node known = nodes.get(advancement.name);
		if (known != null) return known;
		waiting.add(advancement.name);
		ScriptAdvancement before = before(advancement, waiting);
		Node node = new Node(advancement, before == null ? null : place(before, waiting));
		(before == null ? tabs : node.before.next).add(node);
		nodes.put(advancement.name, node);
		return node;
	}

	private ScriptAdvancement before(ScriptAdvancement advancement, Set<String> waiting) {
		if (advancement.before == null) return null;
		String name = "The advancement '" + advancement.name + "'";
		ScriptAdvancement before = all.get(advancement.before);
		if (before == null) {
			problems.put(name + " comes after '" + advancement.before + "', but there's none with that name. So it has its own tab.", advancement.script);
			return null;
		}
		if (!waiting.contains(before.name)) return before;
		problems.put(name + " can't come after '" + before.name + "', because that one comes after it. So it has its own tab.", advancement.script);
		return null;
	}

	/**
	 * Everything at the end of a line has its own row, and what's before it is in the middle of what comes next.
	 *
	 * @return the first row that's still free
	 */
	private static int arrange(Node node, int row) {
		node.row = row;
		if (node.next.isEmpty()) return row + 1;
		int free = row;
		for (Node each : node.next) free = arrange(each, free);
		node.row = (node.next.getFirst().row + node.next.getLast().row) / 2;
		return free;
	}

	/** Null when there's none with this name. */
	Node named(String name) {
		return nodes.get(name);
	}

	/**
	 * What a player sees, the first ones of the tabs first. Hidden ones aren't there until they're done, and neither is what
	 * comes after them.
	 */
	List<Node> visible(Predicate<ScriptAdvancement> isDone) {
		List<Node> visible = new ArrayList<>();
		for (Node tab : tabs) addVisible(tab, true, isDone, visible);
		return visible;
	}

	/** @return whether it's done, or something that comes after it */
	private static boolean addVisible(Node node, boolean isOpen, Predicate<ScriptAdvancement> isDone, List<Node> visible) {
		boolean done = isDone.test(node.advancement);
		boolean shows = done || isOpen && !node.advancement.isHidden;
		int place = visible.size();
		for (Node each : node.next) done |= addVisible(each, shows, isDone, visible);
		// The game can only draw what comes after something that's there.
		if (shows || done) visible.add(place, node);
		return done;
	}
}
