package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.junit.jupiter.api.Test;

/** Where the view of a player is at every moment of a cutscene. */
class CameraPathTest {
	/** The eyes of a player are that much above the place where they stand. */
	private static final double EYES = 1.62;

	private final FakeWorld world = new FakeWorld("world");

	private Location place(double x, double y, double z, float yaw, float pitch) {
		return new Location(world.world(), x, y, z, yaw, pitch);
	}

	private static void assertAt(double x, double y, double z, Location place) {
		assertEquals(x, place.getX(), 0.01);
		assertEquals(y + EYES, place.getY(), 0.01);
		assertEquals(z, place.getZ(), 0.01);
	}

	private static void assertLooks(double yaw, double pitch, Location place) {
		assertEquals(yaw, place.getYaw(), 0.1);
		assertEquals(pitch, place.getPitch(), 0.1);
	}

	@Test
	void straightOn() {
		CameraPath path = new CameraPath(List.of(place(0, 64, 0, 0, 0), place(10, 74, 0, 90, 20)), null);
		assertAt(0, 64, 0, path.at(0));
		assertAt(5, 69, 0, path.at(0.5));
		assertAt(10, 74, 0, path.at(1));
		assertLooks(0, 0, path.at(0));
		assertLooks(45, 10, path.at(0.5));
		assertLooks(90, 20, path.at(1));
		assertEquals(world.world(), path.at(0.5).getWorld());
	}

	@Test
	void throughAllPlacesWithTheSameSpeed() {
		List<Location> places = List.of(place(0, 64, 0, 0, 0), place(3, 64, 0, 0, 0), place(20, 70, 5, 0, 0), place(20, 64, 40, 0, 0), place(-10, 64, 40, 0, 0));
		CameraPath path = new CameraPath(places, null);
		List<Location> steps = new ArrayList<>();
		for (int i = 0; i <= 200; i++) steps.add(path.at(i / 200.0));
		for (Location place : places) {
			double nearest = steps.stream().mapToDouble(step -> step.distance(place.clone().add(0, EYES, 0))).min().orElseThrow();
			assertEquals(0, nearest, 0.4, place.toString());
		}
		double usual = steps.get(0).distance(steps.get(1));
		for (int i = 1; i < steps.size(); i++) assertEquals(usual, steps.get(i - 1).distance(steps.get(i)), usual * 0.05, "step " + i);
	}

	@Test
	void theShortWayAround() {
		CameraPath path = new CameraPath(List.of(place(0, 64, 0, 170, 0), place(10, 64, 0, -170, 0), place(20, 64, 0, 170, 0)), null);
		assertEquals(180, Math.abs(path.at(0.25).getYaw()), 5);
		assertEquals(-170, path.at(0.5).getYaw(), 0.1);
		assertEquals(170, path.at(1).getYaw(), 0.1);
	}

	@Test
	void turningOnTheSpotTakesTimeToo() {
		CameraPath path = new CameraPath(List.of(place(0, 64, 0, 0, 0), place(0, 64, 0, 90, 0), place(0, 64, 0, 90, 0)), null);
		assertAt(0, 64, 0, path.at(0.5));
		assertLooks(45, 0, path.at(0.5));
		assertLooks(90, 0, path.at(1));
	}

	@Test
	void onePlaceStays() {
		CameraPath path = new CameraPath(List.of(place(1, 64, 2, 30, 10)), null);
		for (double part : new double[] {0, 0.3, 1}) {
			assertAt(1, 64, 2, path.at(part));
			assertLooks(30, 10, path.at(part));
		}
	}

	@Test
	void itCanLookAtOnePlaceAllTheTime() {
		Location statue = place(0, 64 + EYES, 0, 0, 0);
		CameraPath path = new CameraPath(List.of(place(0, 64, -10, 77, 77), place(0, 64, 10, 77, 77)), statue);
		assertLooks(0, 0, path.at(0));
		assertLooks(180, 0, path.at(1));
		// It's as high as the camera there.
		assertLooks(0, -45, new CameraPath(List.of(place(0, 54, -10, 0, 0)), statue).at(0));
	}

	@Test
	void whatDoesntWork() {
		assertEquals("A cutscene needs at least one place.",
				assertThrows(IllegalArgumentException.class, () -> new CameraPath(List.of(), null)).getMessage());
		Location other = new Location(new FakeWorld("nether").world(), 0, 0, 0);
		assertEquals("Those places are in different worlds: world and nether.",
				assertThrows(IllegalArgumentException.class, () -> new CameraPath(List.of(place(0, 0, 0, 0, 0), other), null)).getMessage());
		assertEquals("Those places are in different worlds: world and nether.",
				assertThrows(IllegalArgumentException.class, () -> new CameraPath(List.of(place(0, 0, 0, 0, 0)), other)).getMessage());
		assertEquals("This place has no world. Is the world's name right?",
				assertThrows(IllegalArgumentException.class, () -> new CameraPath(List.of(new Location(null, 0, 0, 0)), null)).getMessage());
	}
}
