package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Players on chairs, stairs and the ground. */
class SeatTest extends RunningScriptTest {
	private final FakeWorld world = new FakeWorld("world");
	private final FakeSender steve = FakeSender.player("Steve");
	private final FakeSender alex = FakeSender.player("Alex");
	private final Block stone = world.block(5, 64, 5);
	private TestScript script;

	@BeforeEach
	void setUpWorld() throws Throwable {
		stone.setType(Material.STONE);
		steve.place = world.at(5.5, 64, 3.5);
		alex.place = world.at(8, 64, 5);
		script = start(_ -> {});
	}

	@AfterEach
	void close() {
		runtime.close();
	}

	private static String where(FakeSender who) {
		return who.place.getX() + " " + who.place.getY() + " " + who.place.getZ();
	}

	/** What Steve sits on, or null. */
	private String seat() {
		platform.tick(1);
		List<FakeEntity> there = platform.spawned.stream().filter(entity -> entity.there).toList();
		assertEquals(steve.vehicle == null ? 0 : 1, there.size());
		if (steve.vehicle == null) return null;
		assertEquals(false, there.getFirst().changes.get("setPersistent"));
		assertEquals(there.getFirst().entity(), steve.vehicle);
		return there.getFirst().place.getX() + " " + there.getFirst().place.getY() + " " + there.getFirst().place.getZ();
	}

	/** The server puts someone who gets up on top of what they sat on. */
	private void sneak(FakeSender who, double x, double y, double z) {
		who.vehicle = null;
		who.place = world.at(x, y, z);
		who.place.setYaw(33);
	}

	@Test
	void theyGetUpWhereTheyStood() {
		script.sit(steve.player(), stone);
		assertEquals("5.5 65.0 5.5", seat());
		platform.tick(100);
		sneak(steve, 5.5, 65, 5.5);
		assertNull(seat());
		assertEquals("5.5 64.0 3.5", where(steve));
		assertEquals(33, steve.place.getYaw());
		assertEquals(List.of(), platform.tasks);

		// There's something now.
		script.sit(steve.player(), stone);
		world.block(5, 65, 3).setType(Material.STONE);
		sneak(steve, 5.5, 65, 5.5);
		platform.tick(1);
		assertEquals("5.5 65.0 5.5", where(steve));
		// That's too far to be right.
		steve.place = world.at(50, 64, 5);
		script.sit(steve.player(), stone, 0.25);
		assertEquals("5.5 64.25 5.5", seat());
		sneak(steve, 5.5, 64.25, 5.5);
		platform.tick(1);
		assertEquals("5.5 65.0 5.5", where(steve));
	}

	@Test
	void onlyOneFitsOnABlock() {
		script.sit(steve.player(), stone);
		script.sit(alex.player(), stone);
		assertNull(alex.vehicle);
		script.sit(steve.player(), stone);
		assertEquals("5.5 65.0 5.5", seat());
		// To another one. Afterwards, Steve isn't inside of the first one.
		Block next = world.block(6, 64, 5);
		next.setType(Material.STONE);
		steve.place = world.at(5.5, 64.4, 5.5);
		script.sit(steve.player(), next);
		assertEquals("6.5 65.0 5.5", seat());
		sneak(steve, 6.5, 65, 5.5);
		platform.tick(1);
		assertEquals("5.5 64.0 3.5", where(steve));
		script.sit(alex.player(), stone);
		assertTrue(alex.vehicle != null);
	}

	@Test
	void theyCanSitOnTheGround() {
		script.sit(steve.player());
		assertEquals("5.5 64.0 3.5", seat());
		sneak(steve, 5.5, 64, 3.5);
		assertNull(seat());
		assertEquals("5.5 64.0 3.5", where(steve));
		steve.mode = GameMode.SPECTATOR;
		script.sit(steve.player());
		assertNull(seat());
	}

	@Test
	void itsOverWhenSomethingElseHappens() {
		script.sit(steve.player(), stone);
		stone.setType(Material.AIR);
		platform.tick(1);
		assertNull(seat());
		assertEquals("5.5 64.0 3.5", where(steve));

		stone.setType(Material.STONE);
		script.sit(steve.player(), stone);
		sneak(steve, 200, 80, 5);
		assertNull(seat());
		assertEquals("200.0 80.0 5.0", where(steve), "someone teleported Steve");

		steve.place = world.at(5.5, 64, 3.5);
		script.sit(steve.player(), stone);
		steve.place = world.at(5.5, 64.4, 5.5);
		platform.fire(new PlayerQuitEvent(steve.player(), (net.kyori.adventure.text.Component) null, PlayerQuitEvent.QuitReason.DISCONNECTED));
		assertNull(seat());
		assertEquals("5.5 64.0 3.5", where(steve));

		script.sit(steve.player(), stone);
		runtime.close();
		assertNull(seat());
		assertEquals(List.of(), platform.tasks);
	}

	@Test
	void chairsHaveAFront(@TempDir Path folder) throws IOException {
		Files.writeString(folder.resolve("chair.json"), "{\"elements\": []}");
		PackFolder.current = new PackFolder(folder, _ -> {});
		PackFolder.current.read();
		try {
			ScriptBlock chair = script.customBlock("chair", "chair.json");
			chair.place(stone, BlockFace.EAST);
			platform.spawned.clear();
			script.sit(steve.player(), stone);
			assertEquals("5.5 64.5 5.5", seat());
			assertEquals(270, steve.place.getYaw());
			assertFalse(platform.spawned.isEmpty());
		} finally {
			PackFolder.current = null;
		}
	}
}
