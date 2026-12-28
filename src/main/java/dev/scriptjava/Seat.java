package dev.scriptjava;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

/** Where a player sits, see {@link Script#sit(Player, Block)}. For their game they ride on something invisible. */
final class Seat {
	/** Whoever stood further away than this many blocks gets up on the seat, and not there. */
	private static final double NEAR = 5;
	/** The seat of a chair is half as high as a block, like the one of stairs. */
	private static final double CHAIR = 0.5;
	/** Of all scripts, because there's only room for one player on a block. */
	private static final Map<Player, Seat> ALL = new HashMap<>();

	private final ScriptRuntime script;
	private final Player player;
	/** Null for the ground. */
	private final Block block;
	private final Material type;
	private final Location place;
	/** Where they were before. */
	private final Location before;
	private final Entity entity;
	private final Task timer;

	private Seat(ScriptRuntime script, Player player, Block block, Location place, Location before) {
		this.script = script;
		this.player = player;
		this.block = block;
		type = block == null ? null : block.getType();
		this.place = place;
		this.before = before;
		entity = script.platform().spawn(place, ItemDisplay.class, display -> display.setPersistent(false));
		timer = script.every("sit", 1, _ -> look());
	}

	/** @param height how far the seat is above the bottom of the block, or NaN for the usual one */
	static void sit(ScriptRuntime script, Player player, Block block, double height) {
		if (ALL.values().stream().anyMatch(seat -> block.equals(seat.block))) return;
		BlockFace front = front(script, block);
		Location place = block.getLocation().add(0.5, Double.isNaN(height) ? height(script, block) : height, 0.5);
		if (front == null) place.setYaw(player.getYaw());
		else place.setDirection(front.getDirection());
		sit(script, player, block, place);
	}

	static void sit(ScriptRuntime script, Player player) {
		sit(script, player, null, player.getLocation());
	}

	private static void sit(ScriptRuntime script, Player player, Block block, Location place) {
		if (!script.isRunning() || !player.isOnline() || player.isDead() || player.getGameMode() == GameMode.SPECTATOR) return;
		Seat old = ALL.get(player);
		Location before = old == null ? player.getLocation() : old.before;
		if (old != null) old.stop();
		player.leaveVehicle();
		Seat seat = new Seat(script, player, block, place, before);
		player.setRotation(place.getYaw(), player.getPitch());
		// Another plugin can say no.
		if (seat.entity.addPassenger(player)) ALL.put(player, seat);
		else seat.stop();
	}

	/** Where the front of a chair looks to, or null when it doesn't have one. */
	private static BlockFace front(ScriptRuntime script, Block block) {
		// The high side of stairs is the back.
		return block.getBlockData() instanceof Stairs stairs ? stairs.getFacing().getOppositeFace() : script.platform().blocks().models.frontAt(block);
	}

	private static double height(ScriptRuntime script, Block block) {
		if (script.platform().blocks().models.at(block) != null) return CHAIR;
		if (block.getBlockData() instanceof Stairs stairs && stairs.getHalf() == Bisected.Half.BOTTOM) return CHAIR;
		BoundingBox box = block.getBoundingBox();
		return box.getHeight() == 0 ? 0 : box.getMaxY() - block.getY();
	}

	private void look() {
		if (entity.equals(player.getVehicle()) && (block == null || block.getType() == type)) return;
		getUp();
	}

	/** Ends it, and takes care that they aren't inside of the block then. */
	private void getUp() {
		if (entity.equals(player.getVehicle())) player.leaveVehicle();
		stop();
		Location now = player.getLocation();
		// They can also be somewhere else by now, for example after a teleport.
		if (player.isDead() || Cutscene.isIn(player) || !isNear(now)) return;
		Location to = isNear(before) && isFree(before.getBlock()) ? before.clone() : block == null ? place.clone() : block.getLocation().add(0.5, 1, 0.5);
		to.setYaw(now.getYaw());
		to.setPitch(now.getPitch());
		player.teleport(to);
	}

	private boolean isNear(Location other) {
		return place.getWorld().equals(other.getWorld()) && place.distanceSquared(other) <= NEAR * NEAR;
	}

	private static boolean isFree(Block feet) {
		return feet.isPassable() && feet.getRelative(BlockFace.UP).isPassable();
	}

	private void stop() {
		timer.cancel();
		ALL.remove(player, this);
		entity.remove();
	}

	/** When they leave the server. */
	static void leave(Player player) {
		Seat seat = ALL.get(player);
		if (seat != null) seat.getUp();
	}

	static void leaveAll(ScriptRuntime script) {
		for (Seat seat : List.copyOf(ALL.values())) if (seat.script == script) seat.getUp();
	}
}
