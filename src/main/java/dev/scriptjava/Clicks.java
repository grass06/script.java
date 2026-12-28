package dev.scriptjava;

import java.util.Map;
import java.util.WeakHashMap;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.player.PlayerInteractEvent;

/**
 * A right click on a block has two halves: a player's game says which block it was, and right after that, that they used the item.
 * Most of the time the server knows that it's the same click. But when the code for it changed that block, the second half looks
 * like a click on what's there now, and the code would run again.
 */
final class Clicks {
	/** Both halves come at the same time. In milliseconds. */
	private static final long SAME = 100;

	private final Platform platform;
	private final Map<Player, Long> firstHalves = new WeakHashMap<>();

	Clicks(Platform platform) {
		this.platform = platform;
	}

	/** Ask this for every right click that runs code. */
	boolean isSecondHalf(PlayerInteractEvent event) {
		long now = platform.currentMillis();
		// The server says for the second one that it's not for the block.
		if (event.useInteractedBlock() != Event.Result.DENY) {
			firstHalves.put(event.getPlayer(), now);
			return false;
		}
		Long first = firstHalves.get(event.getPlayer());
		return first != null && now - first < SAME;
	}
}
