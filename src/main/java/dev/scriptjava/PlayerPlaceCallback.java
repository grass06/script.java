package dev.scriptjava;

import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Says a place for a player, like the one of their last checkpoint. */
@FunctionalInterface
public interface PlayerPlaceCallback {
	/** @return null when there's none for this player */
	Location place(Player player) throws Exception;
}
