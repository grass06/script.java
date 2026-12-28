package dev.scriptjava;

import io.papermc.paper.persistence.PersistentDataContainerView;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Container;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * The items or the mobs that scripts made up, and the mark that says which one something is. Players can't see or fake that
 * one, and it's still there after a restart. When two have the same name, the last one counts.
 */
final class Marks<T> {
	static final String NAMESPACE = "script.java";

	private record Named<T>(ScriptRuntime script, String name, T thing) {}

	private final NamespacedKey key;
	private final List<Named<T>> all = new CopyOnWriteArrayList<>();

	Marks(String key) {
		this.key = new NamespacedKey(NAMESPACE, key);
	}

	/**
	 * Checks a name that a script picked.
	 *
	 * @param what like "an item"
	 */
	static String name(String name, String what, String example) {
		if (!name.matches("\\S+")) {
			throw new IllegalArgumentException("'" + name + "' can't be the name of " + what + ". Use one word, like \"" + example + "\".");
		}
		return name.toLowerCase(Locale.ROOT);
	}

	/** The same for what players' games know by its name too, because they're strict with those. */
	static String key(String name, String what, String example) {
		if (!name.matches("[\\w-]+")) {
			throw new IllegalArgumentException("'" + name + "' can't be the name of " + what + ". Use letters, numbers, - and _, like \"" + example + "\".");
		}
		return name.toLowerCase(Locale.ROOT);
	}

	/** Whether it's a recipe of a script. Only those can use what scripts made up: a gem that looks like a diamond is no diamond. */
	static boolean isOurs(Recipe recipe) {
		return recipe instanceof Keyed named && named.getKey().getNamespace().equals(NAMESPACE);
	}

	/** What's in a crafter that wants to make something. */
	static Stream<ItemStack> items(CrafterCraftEvent event) {
		return event.getBlock().getState(false) instanceof Container crafter ? Stream.of(crafter.getInventory().getContents()) : Stream.empty();
	}

	void add(ScriptRuntime script, String name, T thing) {
		all.add(new Named<>(script, name, thing));
	}

	void removeAll(ScriptRuntime script) {
		all.removeIf(each -> each.script == script);
	}

	/** In the order they were made. */
	List<T> things() {
		return all.stream().map(Named::thing).toList();
	}

	List<T> of(ScriptRuntime script) {
		return all.stream().filter(each -> each.script == script).map(Named::thing).toList();
	}

	List<String> names() {
		return all.stream().map(Named::name).distinct().sorted().toList();
	}

	List<String> names(ScriptRuntime script) {
		return all.stream().filter(each -> each.script == script).map(Named::name).distinct().sorted().toList();
	}

	/** Null when no script has it now. */
	T named(String name) {
		return all.reversed().stream().filter(each -> each.name.equalsIgnoreCase(name)).map(Named::thing).findFirst().orElse(null);
	}

	void mark(PersistentDataContainer data, String name) {
		data.set(key, PersistentDataType.STRING, name);
	}

	/** Also when no script has it now. */
	boolean isMarked(PersistentDataContainerView data) {
		return data.has(key, PersistentDataType.STRING);
	}

	/** Null when it's a normal one. */
	T of(PersistentDataContainerView data) {
		String mark = data.get(key, PersistentDataType.STRING);
		return mark == null ? null : named(mark);
	}
}
