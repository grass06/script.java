package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;
import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A player's view flies somewhere, and afterwards everything is like before. */
class CutsceneTest extends RunningScriptTest {
	private final FakeWorld world = new FakeWorld("world");
	private final FakeSender steve = FakeSender.player("Steve");
	private final Player player = steve.player();
	private final List<Location> places = List.of(world.at(0, 100, 0), world.at(10, 100, 0));
	private final PutAway.Returning returning = new PutAway.Returning(platform);

	@BeforeEach
	void setUpPlayer() {
		steve.place = new Location(world.world(), 1, 64, 2, 30, 10);
		steve.mode = GameMode.ADVENTURE;
		steve.canFly = true;
		steve.flies = true;
		platform.online.add(player);
	}

	private FakePlatform.FakeCamera camera() {
		return platform.cameras.getLast();
	}

	/** The game of the player knows about the camera, and the flight starts. */
	private void begin() {
		platform.tick(1);
		camera().known = true;
		platform.tick(1);
	}

	private void assertIsBack() {
		assertEquals(new Location(world.world(), 1, 64, 2, 30, 10), steve.place);
		assertEquals(GameMode.ADVENTURE, steve.mode);
		assertTrue(steve.canFly);
		assertTrue(steve.flies);
		assertFalse(camera().there);
		assertFalse(camera().watched);
		assertEquals(null, platform.whereabouts(player));
	}

	@Test
	void aFlight() throws Throwable {
		Task[] scene = {null};
		start(script -> scene[0] = script.cutscene(player, 10, places).onEnd(() -> heard.add("over in " + steve.mode)));
		assertEquals(GameMode.SPECTATOR, steve.mode);
		assertEquals(world.at(0, 100, 0), steve.place);
		platform.tick(5);
		assertFalse(camera().watched, "the game of the player doesn't know it yet");
		begin();
		assertTrue(camera().watched);
		platform.tick(5);
		assertEquals("5.0 101.62 0.0", camera().at());
		platform.tick(5);
		assertEquals("10.0 101.62 0.0", camera().at());
		assertEquals(List.of(), heard);
		assertFalse(scene[0].isCancelled());
		platform.tick(5);
		assertIsBack();
		assertEquals(List.of("over in ADVENTURE"), heard);
		assertTrue(scene[0].isCancelled());
		platform.tick(100);
		assertEquals(1, heard.size());
	}

	@Test
	void itLooksAtOnePlace() throws Throwable {
		start(script -> script.cutscene(player, 10, places.get(0), places.get(1)).lookAt(world.at(10, 101.62, 10)));
		assertEquals(-45, Location.normalizeYaw(steve.place.getYaw()), 0.1);
		platform.tick(1);
		assertEquals(-45, Location.normalizeYaw(camera().place.getYaw()), 0.1);
		begin();
		platform.tick(10);
		assertEquals(0, Location.normalizeYaw(camera().place.getYaw()), 0.1);
	}

	@Test
	void whoWatchedSomeoneLooksAway() throws Throwable {
		steve.mode = GameMode.SPECTATOR;
		steve.target = FakeSender.player("Alex").player();
		start(script -> script.cutscene(player, 10, places));
		assertEquals(null, steve.target);
		assertEquals(world.at(0, 100, 0), steve.place);
	}

	@Test
	void nobodyCanLookAway() throws Throwable {
		start(script -> script.cutscene(player, 10, places).onEnd(() -> heard.add("over")));
		begin();
		var stops = new PlayerStopSpectatingEntityEvent(player, player);
		platform.fire(stops);
		assertTrue(stops.isCancelled());
		var watchesOther = new PlayerStartSpectatingEntityEvent(player, player, player);
		platform.fire(watchesOther);
		assertTrue(watchesOther.isCancelled());
		var toOther = new PlayerTeleportEvent(player, steve.place, world.at(5, 5, 5), PlayerTeleportEvent.TeleportCause.SPECTATE);
		platform.fire(toOther);
		assertTrue(toOther.isCancelled());
		platform.tick(5);
		assertTrue(camera().watched);
		assertEquals(List.of(), heard);
	}

	@Test
	void sneakingCanSkipIt() throws Throwable {
		start(script -> script.cutscene(player, 1000, places).canSkip().onEnd(() -> heard.add("over")));
		begin();
		platform.fire(new PlayerStopSpectatingEntityEvent(player, player));
		platform.fire(new PlayerStopSpectatingEntityEvent(player, player));
		platform.tick(2);
		assertIsBack();
		assertEquals(List.of("over"), heard);
	}

	@Test
	void cancelRunsNothing() throws Throwable {
		Task[] scene = {null};
		start(script -> scene[0] = script.cutscene(player, 1000, places).onEnd(() -> heard.add("over")));
		begin();
		scene[0].cancel();
		assertIsBack();
		scene[0].cancel();
		platform.tick(5);
		assertEquals(List.of(), heard);
	}

	@Test
	void whoLeavesIsBackFirst() throws Throwable {
		start(script -> script.cutscene(player, 1000, places).onEnd(() -> heard.add("over")));
		begin();
		platform.fire(new PlayerQuitEvent(player, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
		assertIsBack();
		steve.online = false;
		platform.tick(5);
		assertEquals(List.of(), heard);
	}

	@Test
	void aReloadEndsIt() throws Throwable {
		start(script -> script.cutscene(player, 1000, places).onEnd(() -> heard.add("over")));
		begin();
		runtime.close();
		assertIsBack();
		assertEquals(List.of(), heard);
	}

	@Test
	void afterACrashTheyreBackWhenTheyJoin() throws Throwable {
		platform.keepWhereabouts(player, new Whereabouts(world.at(7, 7, 7), GameMode.SURVIVAL, false, false));
		steve.mode = GameMode.SPECTATOR;
		returning.onJoin(new PlayerJoinEvent(player, Component.empty()));
		assertEquals(world.at(7, 7, 7), steve.place);
		assertEquals(GameMode.SURVIVAL, steve.mode);
		assertFalse(steve.canFly);
		assertEquals(null, platform.whereabouts(player));
		returning.onJoin(new PlayerJoinEvent(player, Component.empty()));
		assertEquals(GameMode.SURVIVAL, steve.mode);
	}

	@Test
	void withoutItsWorldTheyreAtTheSpawn() {
		platform.worlds.add("lobby");
		platform.keepWhereabouts(player, new Whereabouts(null, GameMode.SURVIVAL, false, false));
		returning.onJoin(new PlayerJoinEvent(player, Component.empty()));
		assertEquals("lobby", steve.place.getWorld().getName());
		assertEquals(GameMode.SURVIVAL, steve.mode);
	}

	@Test
	void aSecondOneTakesItsPlace() throws Throwable {
		TestScript script = start(it -> it.cutscene(player, 1000, places).onEnd(() -> heard.add("first")));
		begin();
		script.cutscene(player, 10, world.at(50, 50, 50)).onEnd(() -> heard.add("second"));
		assertFalse(platform.cameras.getFirst().there);
		assertEquals(world.at(50, 50, 50), steve.place);
		begin();
		platform.tick(20);
		assertIsBack();
		assertEquals(List.of("second"), heard);
	}

	@Test
	void theNextOneCanStartAtTheEnd() throws Throwable {
		start(script -> script.cutscene(player, 10, places).onEnd(() -> script.cutscene(player, 10, world.at(50, 50, 50))));
		begin();
		platform.tick(10 + Cutscene.BEHIND);
		assertEquals(1, platform.cameras.size());
		platform.tick(1);
		assertEquals(world.at(50, 50, 50), steve.place);
		assertEquals(GameMode.SPECTATOR, steve.mode);
		begin();
		platform.tick(20);
		assertIsBack();
	}

	@Test
	void whoIsTeleportedStaysThere() throws Throwable {
		start(script -> script.cutscene(player, 1000, places).onEnd(() -> heard.add("over")));
		begin();
		Location there = world.at(40, 64, 40);
		platform.fire(new PlayerTeleportEvent(player, steve.place, there, PlayerTeleportEvent.TeleportCause.COMMAND));
		// The server puts them there after the event, and the camera takes them back.
		steve.place = world.at(3, 100, 0);
		var stops = new PlayerStopSpectatingEntityEvent(player, player);
		platform.fire(stops);
		assertFalse(stops.isCancelled(), "it's ending already");
		platform.tick(1);
		assertEquals(there, steve.place);
		assertEquals(GameMode.ADVENTURE, steve.mode);
		assertFalse(camera().there);
		assertEquals(List.of("over"), heard);
	}

	@Test
	void anotherGameModeStays() throws Throwable {
		start(script -> script.cutscene(player, 1000, places));
		begin();
		platform.fire(new PlayerGameModeChangeEvent(player, GameMode.CREATIVE, PlayerGameModeChangeEvent.Cause.COMMAND, null));
		steve.mode = GameMode.CREATIVE;
		platform.tick(1);
		assertEquals(GameMode.CREATIVE, steve.mode);
		assertEquals(new Location(world.world(), 1, 64, 2, 30, 10), steve.place);
	}

	@Test
	void aGameThatTakesThemEndsItFirst() throws Throwable {
		TestScript script = start(it -> it.cutscene(player, 1000, places).onEnd(() -> heard.add("over")));
		begin();
		script.putAway(player);
		assertIsBack();
		assertEquals(List.of(), heard);
	}

	@Test
	void whenItNeverStarts() throws Throwable {
		start(script -> script.cutscene(player, 10, places).onEnd(() -> heard.add("over")));
		platform.tick(300);
		assertIsBack();
		assertEquals(List.of("over"), heard);
	}

	@Test
	void itWaitsUntilTheWorldIsThere() throws Throwable {
		start(script -> script.cutscene(player, 10, places).onEnd(() -> heard.add("over")));
		begin();
		platform.tick(3);
		camera().known = false;
		camera().watched = false;
		platform.tick(50);
		assertEquals("3.0 101.62 0.0", camera().at());
		camera().known = true;
		platform.tick(1);
		assertTrue(camera().watched, "their game forgot the camera, so it has to hear it again");
		platform.tick(7);
		assertEquals("10.0 101.62 0.0", camera().at());
		assertEquals(List.of(), heard);
		platform.tick(5);
		assertIsBack();
		assertEquals(List.of("over"), heard);
	}

	@Test
	void whenAnotherPluginSaysNo() throws Throwable {
		start(script -> script.cutscene(player, 10, places).onEnd(() -> heard.add("over")));
		platform.tick(1);
		camera().allowed = false;
		begin();
		assertIsBack();
		assertEquals(List.of("over"), heard);
	}

	@Test
	void nobodyIsStuckAfterAnError() throws Throwable {
		platform.noCameras = true;
		start(script -> script.cutscene(player, 10, places).onEnd(() -> heard.add("over")));
		assertEquals(GameMode.SPECTATOR, steve.mode);
		platform.tick(5);
		assertEquals(new Location(world.world(), 1, 64, 2, 30, 10), steve.place);
		assertEquals(GameMode.ADVENTURE, steve.mode);
		assertEquals(List.of(), heard);
		assertEquals(1, platform.logged().stream().filter(line -> line.contains("World unloaded")).count(), platform.logged()::toString);
	}

	@Test
	void whenTheCameraIsGone() throws Throwable {
		start(script -> script.cutscene(player, 1000, places).onEnd(() -> heard.add("over")));
		begin();
		camera().there = false;
		platform.tick(1);
		assertIsBack();
		assertEquals(List.of("over"), heard);
	}

	@Test
	void theDeadDontSeeIt() throws Throwable {
		steve.dead = true;
		start(script -> script.cutscene(player, 10, places).onEnd(() -> heard.add("over")));
		platform.tick(1);
		assertEquals(List.of(), platform.cameras);
		assertEquals(GameMode.ADVENTURE, steve.mode);
		assertEquals(List.of("over"), heard);
	}

	@Test
	void whoIsntHereSeesNothing() throws Throwable {
		steve.online = false;
		start(script -> script.cutscene(player, 10, places).onEnd(() -> heard.add("over")));
		platform.tick(20);
		assertEquals(List.of(), platform.cameras);
		assertEquals(List.of(), heard);
	}
}
