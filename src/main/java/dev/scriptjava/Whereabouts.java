package dev.scriptjava;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * Where a player was before a cutscene. It's in their own data, so a crash can't leave them somewhere else as a spectator.
 *
 * @param place null when its world isn't there any more
 */
record Whereabouts(Location place, GameMode mode, boolean canFly, boolean flies) {
	static Whereabouts of(Player player) {
		return new Whereabouts(player.getLocation(), player.getGameMode(), player.getAllowFlight(), player.isFlying());
	}

	Whereabouts with(Location place) {
		return new Whereabouts(place, mode, canFly, flies);
	}

	/** Flying comes with the game mode. */
	Whereabouts with(GameMode mode) {
		boolean canFly = mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR;
		return new Whereabouts(place, mode, canFly, canFly && flies);
	}

	/** Does nothing when they aren't in a cutscene and weren't in one before a crash. */
	static void bringBack(Platform platform, Player player) {
		Whereabouts before = platform.whereabouts(player);
		if (before == null) return;
		platform.keepWhereabouts(player, null);
		// The dead go somewhere else anyway.
		if (!player.isDead()) player.teleport(before.place != null ? before.place : platform.world(platform.worldNames().getFirst()).getSpawnLocation());
		player.setGameMode(before.mode);
		player.setAllowFlight(before.canFly);
		player.setFlying(before.flies);
		player.setFallDistance(0);
		player.setVelocity(new Vector());
	}
}
