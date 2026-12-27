package dev.scriptjava;

import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;
import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * What a player watches, see {@link Script#cutscene(Player, long, List)}. Afterwards they're back where they were. It counts as
 * cancelled as soon as it's over.
 */
public final class Cutscene implements Task {
	/** So many ticks later the picture is where the camera is. That makes it smooth, also when a tick takes too long. */
	static final int BEHIND = 3;
	/** So many ticks the player's game may need until it knows the camera, because it still loads the world there. */
	private static final int MOST_WAITING = 200;
	/** Of all scripts, because a player has only one view. */
	private static final Map<Player, Cutscene> ALL = new HashMap<>();

	private final ScriptRuntime script;
	private final Player player;
	private final long time;
	private final List<Location> places;
	private CameraPath path;
	private boolean canSkip;
	private TaskCallback onEnd = () -> {};
	/** Null until the first tick. */
	private Camera camera;
	private Task timer;
	private boolean watches;
	private int waited;
	/** Ticks since it started, without waiting. */
	private long passed;
	/** While this class itself moves the player. */
	private boolean busy;
	private boolean ending;
	private volatile boolean over;

	Cutscene(ScriptRuntime script, Player player, long time, List<Location> places) {
		this.script = script;
		this.player = player;
		this.time = Math.max(1, time);
		this.places = List.copyOf(places);
		path = new CameraPath(this.places, null);
	}

	/** Looks at one place all the time, like a statue. Without it, the camera looks the same way as the places do. */
	public Cutscene lookAt(Location place) {
		path = new CameraPath(places, place.clone());
		if (timer != null && camera == null && !over) whileBusy(this::goToStart);
		return this;
	}

	/** Players can end it with the key for sneaking. */
	public Cutscene canSkip() {
		canSkip = true;
		return this;
	}

	/** Runs code when it's over and the player is back, also when they skipped it. It doesn't run when they leave, or after {@link #cancel}. */
	public Cutscene onEnd(TaskCallback code) {
		onEnd = code;
		return this;
	}

	/** Ends it now, without running the code for the end. */
	@Override
	public void cancel() {
		if (script.platform().isMainThread()) stop();
		else script.platform().runSync(this::stop);
	}

	@Override
	public boolean isCancelled() {
		return over;
	}

	/** Takes the place of the one before. */
	void start() {
		stop(player);
		if (!script.isRunning() || !player.isOnline()) {
			over = true;
			return;
		}
		if (player.isDead()) {
			endSoon();
			return;
		}
		ALL.put(player, this);
		script.platform().keepWhereabouts(player, Whereabouts.of(player));
		orStop(() -> whileBusy(() -> {
			player.closeInventory();
			player.leaveVehicle();
			player.eject();
			player.setGameMode(GameMode.SPECTATOR);
			// Who was one before can look through someone else.
			if (player.getGameMode() == GameMode.SPECTATOR) player.setSpectatorTarget(null);
			goToStart();
		}));
		timer = script.every("cutscene", 1, _ -> orStop(this::tick));
	}

	/** So nobody is stuck in it after an error. */
	private void orStop(Runnable code) {
		try {
			code.run();
		} catch (RuntimeException e) {
			stop();
			throw e;
		}
	}

	private void goToStart() {
		Location look = path.at(0);
		Location start = places.getFirst().clone();
		start.setYaw(look.getYaw());
		start.setPitch(look.getPitch());
		player.teleport(start);
	}

	private void whileBusy(Runnable code) {
		boolean before = busy;
		busy = true;
		try {
			code.run();
		} finally {
			busy = before;
		}
	}

	private void tick() {
		if (ending) return;
		// Not earlier, because lookAt comes after the start.
		if (camera == null) camera = script.platform().camera(player, path.at(0));
		if (!camera.isThere()) {
			end();
		} else if (!camera.isKnown()) {
			// That's also possible later, when the camera is faster than the world loads.
			watches = false;
			if (++waited > MOST_WAITING) end();
		} else if (!watches) {
			waited = 0;
			whileBusy(() -> watches = camera.lookThrough());
			if (!watches) end();
		} else if (++passed > time + BEHIND) {
			end();
		} else {
			camera.move(path.at(Math.min(1, passed / (double) time)));
		}
	}

	/** Not right now, because this can be in the middle of an event. */
	private void endSoon() {
		if (ending) return;
		ending = true;
		script.later("cutscene", 0, this::end);
	}

	private void end() {
		if (over) return;
		stop();
		script.run("cutscene", onEnd);
	}

	/** Without running any code. */
	private void stop() {
		if (over) return;
		over = true;
		if (timer != null) timer.cancel();
		if (!ALL.remove(player, this)) return;
		whileBusy(() -> {
			if (camera != null) camera.remove();
			Whereabouts.bringBack(script.platform(), player);
		});
	}

	/** Brings a player back at once, before something else happens to them. */
	static void stop(Player player) {
		Cutscene scene = ALL.get(player);
		if (scene != null) scene.stop();
	}

	static void stopAll(ScriptRuntime script) {
		for (Cutscene scene : List.copyOf(ALL.values())) if (scene.script == script) scene.stop();
	}

	static boolean isIn(Player player) {
		return ALL.containsKey(player);
	}

	/** Players can't look away, and others can still do something with them. */
	static void listen(ScriptRuntime script) {
		script.listen(PlayerStopSpectatingEntityEvent.class, EventPriority.LOW, event -> {
			Cutscene scene = of(event.getPlayer(), script);
			// The server does it by itself when the camera is gone.
			if (scene == null || scene.camera == null || !scene.camera.isThere()) return;
			event.setCancelled(true);
			if (scene.canSkip) scene.endSoon();
		});
		script.listen(PlayerStartSpectatingEntityEvent.class, EventPriority.LOW, event -> {
			if (of(event.getPlayer(), script) != null) event.setCancelled(true);
		});
		script.listen(PlayerTeleportEvent.class, EventPriority.LOW, event -> {
			// That's what the menu of spectators does.
			if (event.getCause() == PlayerTeleportEvent.TeleportCause.SPECTATE && of(event.getPlayer(), script) != null) event.setCancelled(true);
		});
		script.listen(PlayerTeleportEvent.class, EventPriority.MONITOR, event -> {
			if (!event.isCancelled() && event.getCause() != PlayerTeleportEvent.TeleportCause.SPECTATE) change(event.getPlayer(), script, before -> before.with(event.getTo().clone()));
		});
		script.listen(PlayerGameModeChangeEvent.class, EventPriority.MONITOR, event -> {
			if (!event.isCancelled()) change(event.getPlayer(), script, before -> before.with(event.getNewGameMode()));
		});
		script.listen(PlayerDeathEvent.class, EventPriority.MONITOR, event -> {
			if (!event.isCancelled()) change(event.getPlayer(), script, before -> before);
		});
	}

	/** The one that a player watches, when it's of this script and goes on. */
	private static Cutscene of(Player player, ScriptRuntime script) {
		Cutscene scene = ALL.get(player);
		return scene == null || scene.script != script || scene.busy || scene.ending ? null : scene;
	}

	/** Someone else did something with a player. That stays, and the cutscene ends. */
	private static void change(Player player, ScriptRuntime script, UnaryOperator<Whereabouts> how) {
		Cutscene scene = ALL.get(player);
		if (scene == null || scene.script != script || scene.busy) return;
		Platform platform = script.platform();
		platform.keepWhereabouts(player, how.apply(platform.whereabouts(player)));
		scene.endSoon();
	}
}
