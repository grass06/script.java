package dev.scriptjava;

import org.bukkit.Location;

/** Something that a player looks through, and that takes them along when it moves. */
interface Camera {
	/** False when something took it away. */
	boolean isThere();

	/** Whether the player's game knows about it already. That takes a moment, and before it nobody can look through it. */
	boolean isKnown();

	/** @return false when another plugin says no */
	boolean lookThrough();

	void move(Location place);

	/** The player looks around by themselves again. */
	void remove();
}
