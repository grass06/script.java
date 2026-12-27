package dev.scriptjava;

import io.papermc.paper.advancement.AdvancementDisplay;
import java.lang.reflect.InvocationTargetException;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** The small windows at the top right. When the server is too different for them, the text comes above the hotbar. */
final class Toasts {
	interface Sender {
		/** @throws ReflectiveOperationException when this server is too different */
		void send(Player to, ItemStack icon, Component text, AdvancementDisplay.Frame frame) throws ReflectiveOperationException;
	}

	/** The one that scripts use, because their methods are static. */
	static volatile Toasts current;

	private final Sender sender;
	private final Consumer<String> log;
	private boolean told;

	Toasts(Sender sender, Consumer<String> log) {
		this.sender = sender;
		this.log = log;
	}

	void show(Player to, ItemStack icon, Component text, AdvancementDisplay.Frame frame) {
		if (icon.isEmpty()) throw new IllegalArgumentException("A toast needs an item as its picture, and air isn't one.");
		try {
			sender.send(to, icon, text, frame);
		} catch (ReflectiveOperationException | LinkageError e) {
			to.sendActionBar(text);
			if (!told) log.accept("toast doesn't work on this server, so the text comes above the hotbar instead: " + (e instanceof InvocationTargetException ? e.getCause() : e));
			told = true;
		}
	}
}
