package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.internal.ScriptClassLoader;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Cod;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Mobs of a script that appear by themselves. */
class MobHomeTest extends RunningScriptTest {
	private static final int SECOND = 20;
	/** Until there are as many as there can be. */
	private static final int LONG = 300 * SECOND;

	private FakeWorld mars = flatWorld();
	private final FakeSender steve = FakeSender.player("Steve");
	private final FakeSender alex = FakeSender.player("Alex");
	private ScriptMob<Zombie> martian;

	@BeforeEach
	void open() {
		platform.knownWorlds.put("mars", mars.world());
	}

	@AfterEach
	void close() {
		runtime.close();
	}

	/** Players stand on it at a height of 64. */
	private static FakeWorld flatWorld() {
		FakeWorld world = new FakeWorld("mars");
		world.ground = 64;
		return world;
	}

	private void put(FakeSender player, double x, double y, double z) {
		player.place = mars.at(x, y, z);
		if (!mars.entities.contains(player.player())) mars.entities.add(player.player());
	}

	private static FakeEntity fake(Entity entity) {
		return (FakeEntity) Proxy.getInvocationHandler(entity);
	}

	/** Martians that never have more than this many around each player. */
	private void startInWorld(int most) throws Throwable {
		start(script -> martian = script.customMob("martian", Zombie.class, "<gold>Martian").spawnsIn(mars.world(), most));
	}

	private Area startInArea(int most, long pause) throws Throwable {
		Area[] area = new Area[1];
		start(script -> {
			area[0] = script.area(mars.world(), 0, 60, 0, 40, 70, 40);
			martian = script.customMob("martian", Zombie.class, "<gold>Martian").spawnsIn(area[0], most, pause);
		});
		return area[0];
	}

	@Test
	void theyComeNearPlayers() throws Throwable {
		put(steve, 0.5, 64, 0.5);
		startInWorld(5);
		assertEquals(List.of(), martian.all());
		platform.tick(LONG);
		assertEquals(5, martian.all().size());
		for (Zombie zombie : martian.all()) {
			double distance = zombie.getLocation().distance(steve.place);
			assertTrue(distance > 23 && distance < 49, "It's " + distance + " blocks away.");
			assertEquals(64, zombie.getY());
			assertEquals("Martian", FakeSender.plain(zombie.customName()));
			// They're gone after a restart, and when nobody is around.
			assertFalse(zombie.isPersistent());
			assertEquals(true, fake(zombie).changes.get("setRemoveWhenFarAway"));
		}
		// Not all in the same direction.
		assertTrue(martian.all().stream().map(zombie -> Math.round(zombie.getYaw())).distinct().count() > 1);
	}

	/** They come one after the other, and not all in the same moment. */
	@Test
	void theyTakeTheirTime() throws Throwable {
		put(steve, 0.5, 64, 0.5);
		startInWorld(100);
		int before = 0;
		for (int i = 0; i < 60; i++) {
			platform.tick(SECOND);
			int now = martian.all().size();
			assertTrue(now - before <= 1);
			before = now;
		}
		assertTrue(before > 1 && before < 40, before + " in a minute");
	}

	@Test
	void thereAreNeverTooManyAroundOnePlayer() throws Throwable {
		put(steve, 0, 64, 0);
		put(alex, 40, 64, 0);
		startInWorld(4);
		platform.tick(LONG);
		for (FakeSender player : List.of(steve, alex)) {
			assertEquals(4, near(player));
			// Nobody sees one appear.
			assertTrue(martian.all().stream().allMatch(zombie -> zombie.getLocation().distance(player.place) >= 23));
		}
		// Someone who's far away has their own ones.
		put(alex, 1000, 64, 1000);
		assertEquals(0, near(alex));
		platform.tick(LONG);
		assertEquals(4, near(steve));
		assertEquals(4, near(alex));
	}

	private long near(FakeSender player) {
		return martian.all().stream().filter(zombie -> zombie.getLocation().distance(player.place) <= 64).count();
	}

	@Test
	void nobodyComesForWhoIsNotReallyThere() throws Throwable {
		put(steve, 0, 64, 0);
		put(alex, 500, 64, 0);
		steve.mode = GameMode.SPECTATOR;
		alex.dead = true;
		startInWorld(5);
		platform.tick(LONG);
		assertEquals(List.of(), martian.all());
		steve.mode = GameMode.CREATIVE;
		platform.tick(LONG);
		assertEquals(5, martian.all().size());
		// The ones that are there don't go only because they killed someone.
		steve.dead = true;
		platform.tick(LONG);
		assertEquals(5, martian.all().size());
	}

	@Test
	void theyGoWhenNobodyIsAround() throws Throwable {
		put(steve, 0, 64, 0);
		startInWorld(5);
		platform.tick(LONG);
		Set<Zombie> before = Set.copyOf(martian.all());
		put(steve, 300, 64, 0);
		platform.tick(SECOND);
		assertTrue(before.stream().noneMatch(zombie -> fake(zombie).there));
		platform.tick(LONG);
		assertEquals(5, martian.all().size());
		mars.entities.clear();
		platform.tick(SECOND);
		assertEquals(List.of(), martian.all());
	}

	@Test
	void theScriptSaysWhere() throws Throwable {
		put(steve, 0, 64, 0);
		start(script -> martian = script.customMob("martian", Zombie.class, "").spawnsIn(mars.world(), 5, place -> place.getX() > 10));
		platform.tick(LONG);
		assertEquals(5, martian.all().size());
		assertTrue(martian.all().stream().allMatch(zombie -> zombie.getX() > 10));
	}

	@Test
	void mistakesInTheConditionAreReported() throws Throwable {
		put(steve, 0, 64, 0);
		start(script -> martian = script.customMob("martian", Zombie.class, "").spawnsIn(mars.world(), 5, _ -> {
			throw new IllegalStateException("no idea");
		}));
		platform.tick(LONG);
		assertEquals(List.of(), martian.all());
		assertTrue(platform.logged().getFirst().contains("no idea"), platform.logged()::toString);
	}

	@Test
	void theyNeedGroundToStandOn() throws Throwable {
		// Too high for them.
		put(steve, 0, 100, 0);
		startInWorld(5);
		platform.tick(LONG);
		assertEquals(List.of(), martian.all());
		put(steve, 0, 74, 0);
		platform.tick(LONG);
		assertEquals(5, martian.all().size());
		assertTrue(martian.all().stream().allMatch(zombie -> zombie.getY() == 64));
	}

	@Test
	void onlyLoadedChunksCount() throws Throwable {
		put(steve, 0, 64, 0);
		mars.isLoaded = (x, _) -> x < 0;
		start(script -> martian = script.customMob("martian", Zombie.class, "").spawnsIn(mars.world(), 5, place -> {
			assertTrue(place.getX() < 0);
			return true;
		}));
		platform.tick(LONG);
		assertEquals(5, martian.all().size());
		assertEquals(List.of(), platform.logged());
	}

	@Test
	void anAreaAlwaysHasThatMany() throws Throwable {
		Area area = startInArea(3, 5 * SECOND);
		put(steve, 20, 64, 150);
		platform.tick(LONG);
		assertEquals(List.of(), martian.all());
		put(steve, 20, 64, 80);
		platform.tick(4 * SECOND);
		assertEquals(3, martian.all().size());
		platform.tick(LONG);
		assertEquals(3, martian.all().size());
		for (Zombie zombie : martian.all()) {
			assertTrue(area.contains(zombie));
			assertEquals(64, zombie.getY());
			assertFalse(zombie.isPersistent());
			assertEquals(false, fake(zombie).changes.get("setRemoveWhenFarAway"));
		}
		// They stay when the player goes away.
		put(steve, 20, 64, 500);
		platform.tick(LONG);
		assertEquals(3, martian.all().size());
	}

	@Test
	void theyDoNotAppearNextToPlayers() throws Throwable {
		put(steve, 20, 64, 20);
		startInArea(50, SECOND);
		platform.tick(LONG);
		assertEquals(50, martian.all().size());
		assertTrue(martian.all().stream().allMatch(zombie -> zombie.getLocation().distance(steve.place) >= 8));
	}

	/** Otherwise nobody would find out why there are none. */
	@Test
	void inASmallAreaTheyComeAnyway() throws Throwable {
		put(steve, 2, 64, 2);
		start(script -> martian = script.customMob("martian", Zombie.class, "").spawnsIn(script.area(mars.world(), 0, 64, 0, 4, 66, 4), 2));
		platform.tick(5 * SECOND);
		assertEquals(2, martian.all().size());
	}

	@Test
	void theNextOneComesAfterThePause() throws Throwable {
		put(steve, 20, 64, 20);
		startInArea(2, Script.minutes(30));
		platform.tick(5 * SECOND);
		List<Zombie> first = martian.all();
		assertEquals(2, first.size());
		fake(first.getFirst()).health = 0;
		platform.tick((int) Script.minutes(15));
		assertEquals(List.of(first.getLast()), martian.all());
		// Each one has its own pause.
		fake(first.getLast()).health = 0;
		platform.tick((int) Script.minutes(14));
		assertEquals(List.of(), martian.all());
		platform.tick((int) Script.minutes(2));
		assertEquals(1, martian.all().size());
		platform.tick((int) Script.minutes(16));
		assertEquals(2, martian.all().size());
	}

	/** It wasn't killed, so nobody has to wait for the next one. */
	@Test
	void oneThatIsUnloadedComesBackAtOnce() throws Throwable {
		put(steve, 20, 64, 20);
		startInArea(1, Script.minutes(30));
		platform.tick(5 * SECOND);
		Zombie first = martian.all().getFirst();
		fake(first).there = false;
		platform.isLoaded = false;
		platform.tick(SECOND);
		platform.isLoaded = true;
		platform.tick(5 * SECOND);
		assertEquals(1, martian.all().size());
		assertFalse(martian.all().contains(first));
	}

	@Test
	void inAWorldTheNextOneAlsoTakesAMoment() throws Throwable {
		put(steve, 0, 64, 0);
		startInWorld(1);
		platform.tick(LONG);
		for (int i = 0; i < 20; i++) {
			fake(martian.all().getFirst()).health = 0;
			platform.tick(4 * SECOND);
			assertEquals(List.of(), martian.all());
			platform.tick(LONG);
			assertEquals(1, martian.all().size());
		}
	}

	@Test
	void whoRunsAwayFromTheAreaIsReplaced() throws Throwable {
		Area area = startInArea(1, Script.minutes(30));
		put(steve, 20, 64, 20);
		platform.tick(5 * SECOND);
		Zombie first = martian.all().getFirst();
		fake(first).place = mars.at(80, 64, 20);
		platform.tick(5 * SECOND);
		assertEquals(List.of(first), martian.all());
		fake(first).place = mars.at(100, 64, 20);
		platform.tick(5 * SECOND);
		assertFalse(fake(first).there);
		assertEquals(1, martian.all().size());
		assertTrue(area.contains(martian.all().getFirst()));
	}

	@Test
	void theyGoWithTheScript() throws Throwable {
		put(steve, 0, 64, 0);
		startInWorld(5);
		Zombie own = martian.spawn(mars.at(10, 64, 10));
		platform.tick(LONG);
		// The one that the script made doesn't count.
		List<Zombie> all = martian.all();
		assertEquals(6, all.size());
		runtime.close();
		for (Zombie zombie : all) assertEquals(zombie.equals(own), fake(zombie).there);
		assertTrue(own.isPersistent());
	}

	@Test
	void anotherScriptCanNotTakeThem() throws Throwable {
		put(steve, 0, 64, 0);
		ScriptRuntime other = new ScriptRuntime("Other", "Other.java", platform, reporter,
				new ScriptClassLoader(Map.of(), getClass().getClassLoader()), new SettingsFolder(settingsFolder).of("Other"));
		start(other, script -> script.customMob("king", Zombie.class, "").naturally(100));
		startInWorld(5);
		platform.tick(LONG);
		assertEquals(5, martian.all().size());
		assertEquals(List.of(), Script.customMob("king").all());
		other.close();
	}

	/** For example when someone copied the file. Only the last one counts, and the other one can't fill the world with them. */
	@Test
	void twoScriptsCanHaveTheSameName() throws Throwable {
		put(steve, 0, 64, 0);
		startInWorld(5);
		ScriptRuntime copy = new ScriptRuntime("Copy", "Copy.java", platform, reporter,
				new ScriptClassLoader(Map.of(), getClass().getClassLoader()), new SettingsFolder(settingsFolder).of("Copy"));
		start(copy, script -> martian = script.customMob("martian", Zombie.class, "").spawnsIn(mars.world(), 3));
		platform.tick(LONG);
		assertEquals(3, martian.all().size());
		assertEquals(3, platform.spawned.stream().filter(mob -> mob.there).count());
		copy.close();
	}

	@Test
	void whenSomethingForbidsItNobodyIsThere() throws Throwable {
		put(steve, 0, 64, 0);
		boolean[] isForbidden = {true};
		start(script -> {
			martian = script.customMob("martian", Zombie.class, "").spawnsIn(mars.world(), 5);
			script.on(CreatureSpawnEvent.class, event -> {
				assertEquals(SpawnReason.NATURAL, event.getSpawnReason());
				event.setCancelled(isForbidden[0]);
			});
		});
		platform.tick(LONG);
		assertEquals(List.of(), martian.all());
		isForbidden[0] = false;
		platform.tick(LONG);
		assertEquals(5, martian.all().size());
	}

	@Test
	void onPeacefulThereAreNoMonsters() throws Throwable {
		put(steve, 0, 64, 0);
		mars.difficulty = Difficulty.PEACEFUL;
		@SuppressWarnings("unchecked") ScriptMob<Cow>[] cow = new ScriptMob[1];
		start(script -> {
			martian = script.customMob("martian", Zombie.class, "").spawnsIn(mars.world(), 5);
			cow[0] = script.customMob("mooncow", Cow.class, "").spawnsIn(mars.world(), 3);
		});
		platform.tick(LONG);
		assertEquals(List.of(), martian.all());
		assertEquals(3, cow[0].all().size());
		mars.difficulty = Difficulty.EASY;
		platform.tick(LONG);
		assertEquals(5, martian.all().size());
		// The game only takes the nearest ones away.
		mars.difficulty = Difficulty.PEACEFUL;
		platform.tick(SECOND);
		assertEquals(List.of(), martian.all());
		assertEquals(3, cow[0].all().size());
	}

	@Test
	void theOnlyOneStaysTheOnlyOne() throws Throwable {
		put(steve, 0, 64, 0);
		start(script -> martian = script.customMob("martian", Zombie.class, "").onlyOne().spawnsIn(mars.world(), 5));
		Zombie own = martian.spawn(mars.at(10, 64, 10));
		platform.tick(LONG);
		assertEquals(List.of(own), martian.all());
		fake(own).health = 0;
		platform.tick(LONG);
		assertEquals(1, martian.all().size());
		assertFalse(martian.all().contains(own));
	}

	@Test
	void theWorldCanGoAndComeBack() throws Throwable {
		put(steve, 0, 64, 0);
		startInWorld(5);
		platform.tick(LONG);
		platform.knownWorlds.put("mars", null);
		platform.isLoaded = false;
		platform.tick(LONG);
		mars = flatWorld();
		platform.knownWorlds.put("mars", mars.world());
		platform.isLoaded = true;
		mars.entities.add(steve.player());
		put(steve, 0, 64, 0);
		platform.tick(LONG);
		List<Zombie> now = martian.all().stream().filter(zombie -> zombie.getWorld() == mars.world()).toList();
		assertEquals(5, now.size());
		assertEquals(List.of(), platform.logged());
	}

	/** One block of a room that's 5 by 5 blocks big. */
	private void ceiling(int y) {
		for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) mars.block(x, y, z).setType(Material.GLASS);
	}

	private <T extends LivingEntity> int countInRoom(Class<T> type, double size) throws Throwable {
		int[] count = new int[1];
		start(script -> {
			ScriptMob<T> mob = script.customMob("martian", type, "").size(size).spawnsIn(script.area(mars.world(), 0, 64, 0, 4, 80, 4), 2);
			platform.tick(5 * SECOND);
			// The roof has room too.
			count[0] = (int) mob.all().stream().filter(each -> each.getY() == 64).count();
			mob.all().forEach(Entity::remove);
		});
		runtime.close();
		setUpRuntime();
		return count[0];
	}

	@Test
	void theyNeedEnoughRoom() throws Throwable {
		put(steve, 2, 64, 30);
		ceiling(65);
		for (int y = 66; y < 81; y++) ceiling(y);
		assertEquals(0, countInRoom(Zombie.class, 1));
		mars.blocks.clear();
		for (int y = 66; y < 81; y++) ceiling(y);
		assertEquals(2, countInRoom(Zombie.class, 1));
		// It's almost four blocks high, and wider than one.
		assertEquals(0, countInRoom(Zombie.class, 2));
		mars.blocks.clear();
		for (int y = 68; y < 81; y++) ceiling(y);
		assertEquals(2, countInRoom(Zombie.class, 2));
	}

	@Test
	void fishComeInTheWater() throws Throwable {
		put(steve, 2, 64, 30);
		assertEquals(0, countInRoom(Cod.class, 1));
		for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) mars.block(x, 64, z).setType(Material.WATER);
		assertEquals(2, countInRoom(Cod.class, 1));
		assertEquals(0, countInRoom(Zombie.class, 1));
	}

	@Test
	void thePlaceIsSafe() throws Throwable {
		put(steve, 2, 64, 30);
		for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) mars.block(x, 63, z).setType(x == 0 && z == 0 ? Material.STONE : Material.MAGMA_BLOCK);
		start(script -> martian = script.customMob("martian", Zombie.class, "").spawnsIn(script.area(mars.world(), 0, 64, 0, 4, 66, 4), 2));
		platform.tick(60 * SECOND);
		assertEquals(Set.of(mars.at(0.5, 64, 0.5)), martian.all().stream().map(Entity::getLocation).peek(place -> place.setYaw(0))
				.collect(Collectors.toSet()));
	}

	@Test
	void mistakesAreExplained() throws Throwable {
		start(script -> martian = script.customMob("martian", Zombie.class, ""));
		World none = null;
		assertEquals("This world isn't there. Is its name right?",
				assertThrows(IllegalArgumentException.class, () -> martian.spawnsIn(none, 5)).getMessage());
		assertEquals("A whole world is too big for that. Take an area in it: area(corner, otherCorner).",
				assertThrows(IllegalStateException.class, () -> martian.spawnsIn(Area.whole(runtime, mars.world()), 5)).getMessage());
	}

	@Test
	void afterItIsClosedNobodyComes() throws Throwable {
		put(steve, 0, 64, 0);
		TestScript script = start(_ -> {});
		runtime.close();
		script.customMob("martian", Zombie.class, "").spawnsIn(mars.world(), 5);
		platform.tick(LONG);
		assertEquals(List.of(), platform.spawned);
	}
}
