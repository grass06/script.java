package dev.scriptjava;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** A display without an item. The game itself makes the way between two of its places smooth. */
final class BukkitCamera implements Camera {
	private final Player player;
	private final ItemDisplay display;

	/** @param smoothTicks how long it takes to get to the next place */
	BukkitCamera(Plugin plugin, Player player, Location place, int smoothTicks) {
		this.player = player;
		display = place.getWorld().spawn(place, ItemDisplay.class, display -> {
			// The server forgets the direction of the place when it spawns displays.
			display.setRotation(place.getYaw(), place.getPitch());
			display.setVisibleByDefault(false);
			display.setPersistent(false);
			display.setTeleportDuration(smoothTicks);
		});
		makePrecise(display);
		player.showEntity(plugin, display);
	}

	/** Otherwise the server rounds where it looks, and slow turns shake. This isn't in Paper's API. */
	private static void makePrecise(Entity entity) {
		try {
			Object handle = entity.getClass().getMethod("getHandle").invoke(entity);
			handle.getClass().getMethod("setRequiresPrecisePosition", boolean.class).invoke(handle, true);
		} catch (ReflectiveOperationException e) {
			// It shakes a bit then, but all the rest works.
		}
	}

	@Override
	public boolean isThere() {
		// Not isValid, because that's also false while the world around it loads.
		return !display.isDead();
	}

	@Override
	public boolean isKnown() {
		return display.getTrackedBy().contains(player);
	}

	@Override
	public boolean lookThrough() {
		if (player.getGameMode() != GameMode.SPECTATOR) return false;
		// The server only tells the game about it when it's another one than before.
		if (display.equals(player.getSpectatorTarget())) player.setSpectatorTarget(null);
		player.setSpectatorTarget(display);
		return display.equals(player.getSpectatorTarget());
	}

	@Override
	public void move(Location place) {
		display.teleport(place);
	}

	@Override
	public void remove() {
		if (player.getGameMode() == GameMode.SPECTATOR) player.setSpectatorTarget(null);
		display.remove();
	}
}
