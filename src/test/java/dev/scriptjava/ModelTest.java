package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import dev.scriptjava.internal.ScriptClassLoader;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Zombie;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 3D models in the world: of mobs, of NPCs and those that only stand there. */
class ModelTest extends RunningScriptTest {
	/** The ones of a robot that have something to see, in their order. */
	private static final int LEGS = 0;
	private static final int HEAD = 2;
	private static final int LEFT_ARM = 3;
	private static final int RIGHT_ARM = 4;
	private static final int BONES = 5;

	@TempDir
	Path folder;
	private final FakeWorld world = new FakeWorld("world");
	private final Location place = world.at(0, 64, 0);
	private ScriptMob<Zombie> golem;
	private FakeEntity mob;

	@BeforeEach
	void fill() throws IOException {
		PackFolder.current = new PackFolder(folder, _ -> {});
		save("robot.bbmodel", FakeProject.robot());
	}

	@AfterEach
	void close() {
		runtime.close();
		PackFolder.current = null;
	}

	private void save(String name, FakeProject project) throws IOException {
		Files.write(folder.resolve(name), project.bytes());
		PackFolder.current.read();
	}

	private void startWithGolem() throws Throwable {
		start(script -> golem = script.customMob("golem", Zombie.class, "<gold>Golem").model("robot.bbmodel"));
		mob = fake(golem.spawn(place));
		platform.tick(4);
	}

	private static FakeEntity fake(Entity entity) {
		return (FakeEntity) Proxy.getInvocationHandler(entity);
	}

	/** What's in the world now. */
	private <E extends Entity> List<FakeEntity> all(Class<E> type) {
		return platform.entities(type).stream().map(ModelTest::fake).toList();
	}

	/** What the others ride on. */
	private FakeEntity seat() {
		return all(ItemDisplay.class).stream().filter(each -> !each.changes.containsKey("setItemStack")).findFirst().orElseThrow();
	}

	private List<FakeEntity> bones() {
		return all(ItemDisplay.class).stream().filter(each -> each.changes.containsKey("setItemStack")).toList();
	}

	private String look(int bone) {
		return bones().get(bone).changes.get("setItemStack").toString();
	}

	private Transformation at(int bone) {
		return (Transformation) bones().get(bone).changes.get("setTransformation");
	}

	/** Where something is that points to the front in Blockbench. The game turns all items around. */
	private Vector3f front(int bone) {
		return at(bone).getLeftRotation().transform(new Vector3f(0, 0, 1));
	}

	/** How many degrees it's turned away from the south. */
	private double turned(int bone) {
		return Math.toDegrees(front(bone).angle(new Vector3f(0, 0, 1)));
	}

	private static void assertClose(double x, double y, double z, Vector3f found) {
		assertTrue(found.distance((float) x, (float) y, (float) z) < 0.01, () -> "It's " + found);
	}

	private EntityDamageByEntityEvent hit(Entity attacker, Entity by, Entity target) {
		DamageSource source = FakeWorld.proxy(DamageSource.class, (_, method, _) -> {
			if (method.getName().equals("getCausingEntity")) return attacker;
			throw new UnsupportedOperationException(method.toString());
		});
		EntityDamageByEntityEvent event = new EntityDamageByEntityEvent(by, target, DamageCause.ENTITY_ATTACK, source,
				new HashMap<>(Map.of(DamageModifier.BASE, 1.0)), new HashMap<>(Map.of(DamageModifier.BASE, _ -> -0.0)), false);
		platform.fire(event);
		return event;
	}

	private void kill() {
		mob.health = 0;
		platform.fire(new EntityDeathEvent((LivingEntity) mob.entity(), null, new ArrayList<>(), 5));
	}

	/** The game does that one second after it died. */
	private void remove(EntityRemoveEvent.Cause cause) {
		mob.there = false;
		platform.fire(new EntityRemoveEvent(mob.entity(), cause));
	}

	@Test
	void aMobWithAModelIsInvisibleAndTheBonesAreWhereItIs() throws Throwable {
		startWithGolem();
		assertEquals(true, mob.changes.get("hidden"));
		assertEquals(world.at(0, 64.5, 0), seat().place);
		assertEquals(BONES, bones().size());
		assertEquals(BONES + 1, seat().riders.size());
		assertEquals("bone/robot/0", look(LEGS));
		for (FakeEntity each : all(ItemDisplay.class)) assertEquals(false, each.changes.get("setPersistent"));
		// The neck is 24 pixels above the ground, and the bones ride half a block above it.
		assertClose(0, 1, 0, at(HEAD).getTranslation());
	}

	/** That's where players and arrows hit it. */
	@Test
	void theMobIsAsHighAsItsModel() throws Throwable {
		startWithGolem();
		assertEquals(2.0, mob.changes.get("height"));
		save("robot.bbmodel", new FakeProject("free").picture(16, 16).cube("box", "-8, 0, -8", "8, 24, 8").tree("box"));
		platform.tick(20);
		assertEquals(1.5, mob.changes.get("height"));
		runtime.close();
		assertNull(mob.changes.get("height"));
	}

	@Test
	void itLooksWhereTheMobLooks() throws Throwable {
		startWithGolem();
		// To the south, like everything with a yaw of 0.
		assertClose(0, 0, 1, front(LEGS));
		mob.changes.put("setBodyYaw", 90f);
		mob.place.setYaw(180);
		platform.tick(4);
		assertClose(-1, 0, 0, front(LEGS));
		assertClose(0, 0, -1, front(HEAD));
		mob.place.setPitch(90);
		platform.tick(4);
		assertClose(0, -1, 0, front(HEAD));
		assertClose(-1, 0, 0, front(LEGS));
	}

	@Test
	void theyGoWithTheMobAndItWalks() throws Throwable {
		startWithGolem();
		FakeEntity seat = seat();
		for (int i = 1; i <= 10; i++) {
			mob.place = world.at(i, 64, 0);
			platform.tick(2);
		}
		assertEquals(seat, seat());
		assertEquals(world.at(10, 64.5, 0), seat.place);
		// One arm goes to the front, and the other one to the back.
		float left = new Vector3f(0, -1, 0).rotate(at(LEFT_ARM).getLeftRotation()).z;
		float right = new Vector3f(0, -1, 0).rotate(at(RIGHT_ARM).getLeftRotation()).z;
		assertTrue(Math.abs(left) > 0.1 && Math.abs(left + right) < 0.01, () -> left + " and " + right);
		platform.tick(20);
		assertTrue(Math.abs(new Vector3f(0, -1, 0).rotate(at(RIGHT_ARM).getLeftRotation()).z) < 0.01);
	}

	@Test
	void itIsMadeAgainAfterAJumpAndWhenAPartIsMissing() throws Throwable {
		startWithGolem();
		FakeEntity first = seat();
		mob.place = world.at(100, 64, 0);
		platform.tick(2);
		assertFalse(first.there);
		assertEquals(world.at(100, 64.5, 0), seat().place);
		assertEquals(BONES, bones().size());
		bones().get(HEAD).there = false;
		platform.tick(2);
		assertEquals(BONES, bones().size());
		mob.place = new FakeWorld("other").at(100, 64, 0);
		platform.tick(2);
		assertEquals("other", seat().place.getWorld().getName());
		assertEquals(1, all(TextDisplay.class).size());
	}

	@Test
	void whatNobodySeesIsNotSent() throws Throwable {
		startWithGolem();
		seat().isSeen = false;
		Transformation before = at(LEFT_ARM);
		platform.tick(20);
		assertEquals(before, at(LEFT_ARM));
		seat().isSeen = true;
		platform.tick(2);
		assertNotEquals(before, at(LEFT_ARM));
	}

	@Test
	void theNameIsAboveIt() throws Throwable {
		startWithGolem();
		FakeEntity name = all(TextDisplay.class).getFirst();
		assertEquals("Golem", FakeSender.plain((Component) name.changes.get("text")));
		// It's 2 blocks high.
		assertClose(0, 1.75, 0, ((Transformation) name.changes.get("setTransformation")).getTranslation());
		mob.changes.put("customName", Component.text("Bob"));
		mob.size = 2;
		platform.tick(2);
		assertEquals(Component.text("Bob"), name.changes.get("text"));
		assertClose(0, 3.75, 0, ((Transformation) name.changes.get("setTransformation")).getTranslation());
		assertClose(2, 2, 2, at(HEAD).getScale());
		mob.changes.put("setCustomNameVisible", false);
		platform.tick(2);
		assertEquals(List.of(), all(TextDisplay.class));
		assertEquals(BONES, bones().size());
	}

	@Test
	void itIsRedForAMomentWhenItGetsHurt() throws Throwable {
		startWithGolem();
		hit(FakeSender.player("Steve").player(), FakeSender.player("Steve").player(), mob.entity());
		platform.tick(2);
		assertEquals("bone/robot/0 in red", look(LEGS));
		platform.tick(10);
		assertEquals("bone/robot/0", look(LEGS));
	}

	@Test
	void itAttacksWithItsArm() throws Throwable {
		startWithGolem();
		FakeSender steve = FakeSender.player("Steve");
		hit(mob.entity(), mob.entity(), steve.player());
		platform.tick(4);
		assertTrue(turned(RIGHT_ARM) > 60, () -> "It's " + turned(RIGHT_ARM));
		platform.tick(20);
		assertEquals(0, turned(RIGHT_ARM), 0.1);

		FakeEntity arrow = new FakeEntity(Arrow.class, place);
		arrow.shooter = (Zombie) mob.entity();
		platform.fire(new ProjectileLaunchEvent(arrow.entity()));
		platform.tick(4);
		assertTrue(turned(RIGHT_ARM) > 60);
		platform.tick(20);
		// It was that moment, and not when the arrow gets there.
		hit(mob.entity(), arrow.entity(), steve.player());
		platform.tick(4);
		assertEquals(0, turned(RIGHT_ARM), 0.1);
	}

	@Test
	void scriptsPlayAnimations() throws Throwable {
		startWithGolem();
		Script.animate(mob.entity(), "WAVE");
		platform.tick(10);
		assertTrue(turned(LEFT_ARM) > 100, () -> "It's " + turned(LEFT_ARM));
		// What the script wants is more important.
		hit(mob.entity(), mob.entity(), FakeSender.player("Steve").player());
		platform.tick(4);
		assertEquals(0, turned(RIGHT_ARM), 0.1);
		Script.animate(mob.entity(), "idle");
		platform.tick(6);
		assertTrue(turned(LEFT_ARM) < 10);
		assertEquals("robot.bbmodel has no animation \"dance\". It has attack, death, idle, sleep, walk, wave.",
				assertThrows(IllegalArgumentException.class, () -> Script.animate(mob.entity(), "dance")).getMessage());

		FakeEntity normal = new FakeEntity(Zombie.class, place);
		assertEquals("Zombie has no 3D model, so there are no animations. A mob gets one with customMob(...).model(\"golem.bbmodel\").",
				assertThrows(IllegalArgumentException.class, () -> Script.animate(normal.entity(), "wave")).getMessage());
		normal.there = false;
		Script.animate(normal.entity(), "wave");
	}

	@Test
	void anAnimationCanStartBeforeItsBonesAreThere() throws Throwable {
		startWithGolem();
		platform.tick(100);
		mob = fake(golem.spawn(world.at(50, 64, 0)));
		Script.animate(mob.entity(), "sleep");
		platform.tick(24);
		List<FakeEntity> second = bones().subList(BONES, 2 * BONES);
		Transformation head = (Transformation) second.get(HEAD).changes.get("setTransformation");
		// It lies on the ground.
		assertTrue(Math.abs(head.getTranslation().z) > 0.7, () -> "It's " + head.getTranslation());
	}

	@Test
	void aDeadOneFinishesItsAnimation() throws Throwable {
		startWithGolem();
		kill();
		platform.tick(20);
		remove(EntityRemoveEvent.Cause.DEATH);
		platform.tick(10);
		assertEquals(BONES, bones().size());
		assertEquals(List.of(), all(TextDisplay.class));
		assertTrue(Math.abs(at(HEAD).getTranslation().z) > 0.7);
		// The animation has its own look.
		assertEquals("bone/robot/0", look(LEGS));
		platform.tick(12);
		assertEquals(List.of(), all(ItemDisplay.class));
	}

	@Test
	void withoutAnAnimationForThatItFallsOver() throws Throwable {
		save("box.bbmodel", new FakeProject("free").picture(16, 16).cube("box", "-8, 0, -8", "8, 16, 8").tree("box"));
		start(script -> golem = script.customMob("golem", Zombie.class, "").model("box.bbmodel"));
		mob = fake(golem.spawn(place));
		platform.tick(4);
		kill();
		platform.tick(16);
		assertEquals("bone/box/0 in red", look(LEGS));
		assertClose(-1, 0, 0, at(LEGS).getLeftRotation().transform(new Vector3f(0, 1, 0)).absolute().negate());
		platform.tick(6);
		assertEquals(List.of(), all(ItemDisplay.class));
	}

	@Test
	void nothingComesBackOfADeadOne() throws Throwable {
		startWithGolem();
		kill();
		platform.tick(4);
		remove(EntityRemoveEvent.Cause.DEATH);
		bones().get(HEAD).there = false;
		platform.tick(2);
		assertEquals(List.of(), all(ItemDisplay.class));
	}

	@Test
	void itGoesWithTheMob() throws Throwable {
		startWithGolem();
		remove(EntityRemoveEvent.Cause.UNLOAD);
		assertEquals(List.of(), all(ItemDisplay.class));
		platform.tick(10);
		assertEquals(List.of(), all(ItemDisplay.class));
		assertEquals(List.of(), all(TextDisplay.class));
	}

	@Test
	void onlyANewOneAppearsWithAnAnimation() throws Throwable {
		save("robot.bbmodel", FakeProject.robot().animation("spawn", "once", 5, FakeProject.turning("body", 5, 90, 90)));
		startWithGolem();
		platform.tick(10);
		assertTrue(Math.abs(at(HEAD).getTranslation().z) > 0.7, () -> "It's " + at(HEAD).getTranslation());
		remove(EntityRemoveEvent.Cause.UNLOAD);
		mob.there = true;
		mob.age = 200;
		platform.fire(new EntityAddToWorldEvent(mob.entity(), world.world()));
		platform.tick(10);
		assertClose(0, 1, 0, at(HEAD).getTranslation());
	}

	@Test
	void mobsAreVisibleAgainWithoutTheScript() throws Throwable {
		startWithGolem();
		runtime.close();
		assertEquals(false, mob.changes.get("hidden"));
		assertEquals(List.of(), all(ItemDisplay.class));
		assertEquals(List.of(), all(TextDisplay.class));

		// The next version finds the mob, and this time it has no model.
		runtime = runtime(new ScriptClassLoader(Map.of(), getClass().getClassLoader()));
		start(script -> golem = script.customMob("golem", Zombie.class, "Golem"));
		platform.tick(4);
		assertEquals(List.of(mob.entity()), golem.all());
		assertEquals(false, mob.changes.get("hidden"));
		assertEquals(List.of(), all(ItemDisplay.class));
		golem.model("robot.bbmodel");
		platform.tick(4);
		assertEquals(true, mob.changes.get("hidden"));
		assertEquals(BONES, bones().size());
	}

	@Test
	void mobsOfDeletedScriptsAreVisibleAgain() throws Throwable {
		Listener owner = new Listener() {};
		ScriptModels.watch(platform, owner);
		startWithGolem();
		assertEquals(true, mob.changes.get("hidden"));
		runtime.close();
		mob.changes.put("hidden", true);
		platform.fire(new EntityAddToWorldEvent(mob.entity(), world.world()));
		assertEquals(false, mob.changes.get("hidden"));
	}

	@Test
	void aChangedFileIsShownRightAway() throws Throwable {
		startWithGolem();
		save("robot.bbmodel", new FakeProject("free").picture(16, 16).cube("box", "-8, 0, -8", "8, 16, 8").tree("box"));
		PackFolder.current.read();
		platform.tick(20);
		assertEquals(1, bones().size());
		// While someone saves a broken one, it stays like it is.
		Files.writeString(folder.resolve("robot.bbmodel"), "{");
		PackFolder.current.read();
		platform.tick(20);
		assertEquals(1, bones().size());
		assertEquals(List.of(), platform.logs);
	}

	@Test
	void aMissingFileIsAnErrorRightAway() {
		IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> start(script -> script.customMob("golem", Zombie.class, "").model("golem.bbmodel")));
		assertTrue(error.getMessage().contains("golem.bbmodel"), error.getMessage());
	}

	@Test
	void somethingCanJustStandThere() throws Throwable {
		Model[] windmill = {null};
		start(script -> windmill[0] = script.model(world.at(5, 64, 5), "robot.bbmodel"));
		platform.tick(4);
		assertEquals(world.at(5, 64.5, 5), seat().place);
		assertEquals(0f, seat().changes.get("setShadowRadius"));
		FakeEntity box = all(Interaction.class).getFirst();
		assertEquals(0f, box.changes.get("setInteractionWidth"));

		windmill[0].size(2).onClick(player -> heard.add(player.getName()));
		platform.tick(2);
		assertClose(2, 2, 2, at(HEAD).getScale());
		assertEquals(4f, box.changes.get("setInteractionHeight"));
		platform.fire(new PrePlayerAttackEntityEvent(FakeSender.player("Steve").player(), box.entity(), true));
		assertEquals(List.of("Steve"), heard);

		windmill[0].animate("wave");
		platform.tick(10);
		assertTrue(turned(LEFT_ARM) > 100);
		assertEquals("robot.bbmodel has no animation \"turn\". It has attack, death, idle, sleep, walk, wave.",
				assertThrows(IllegalArgumentException.class, () -> windmill[0].animate("turn")).getMessage());

		Location east = world.at(7, 64, 5);
		east.setYaw(-90);
		windmill[0].move(east);
		platform.tick(4);
		assertEquals(world.at(7, 64.5, 5), seat().place);
		assertClose(1, 0, 0, front(LEGS));
		windmill[0].remove();
		assertEquals(List.of(), platform.entities(Entity.class));
		platform.tick(20);
		assertEquals(List.of(), platform.entities(Entity.class));
	}

	@Test
	void whatIsNoProjectIsOnePiece() throws Throwable {
		Files.writeString(folder.resolve("chair.json"), "{\"parent\": \"block/stone\"}");
		start(script -> {
			script.model(place, "chair.json");
			script.model(world.at(3, 64, 0), "mypack:robot");
		});
		platform.tick(4);
		assertEquals(2, bones().size());
		assertEquals("robot", look(1));
		assertClose(0, 0, 0, at(0).getTranslation());
	}

	@Test
	void animationsHaveSounds() throws Throwable {
		save("bell.bbmodel", new FakeProject("free").picture(16, 16).cube("box", "-8, 0, -8", "8, 16, 8").tree("box")
				.animation("ring", "once", 0.5, FakeProject.sounds("0 minecraft:block.bell.use", "0.5 mypack:echo")).animation("idle", "loop", 2, FakeProject.sounds("1 mypack:wind")));
		Model[] bell = {null};
		start(script -> bell[0] = script.model(world.at(5, 64, 5), "bell.bbmodel"));
		platform.tick(41);
		assertEquals(List.of("mypack:wind 1.0 1.0 at 5 64 5"), world.sounds);
		world.sounds.clear();
		bell[0].animate("ring");
		platform.tick(4);
		assertEquals(List.of("minecraft:block.bell.use 1.0 1.0 at 5 64 5"), world.sounds);
		platform.tick(10);
		assertEquals(List.of("minecraft:block.bell.use 1.0 1.0 at 5 64 5", "mypack:echo 1.0 1.0 at 5 64 5"), world.sounds);
	}

	@Test
	void anNpcCanHaveOne() throws Throwable {
		Npc[] guard = {null};
		start(script -> guard[0] = script.npc(place, "Guard").model("robot.bbmodel"));
		platform.tick(4);
		FakeEntity npc = fake(guard[0].entity());
		assertEquals(true, npc.changes.get("hidden"));
		assertEquals(2.0, npc.changes.get("height"));
		assertEquals("Guard", FakeSender.plain((Component) all(TextDisplay.class).getFirst().changes.get("text")));
		guard[0].animate("wave");
		platform.tick(10);
		assertTrue(turned(LEFT_ARM) > 100);
		guard[0].animate("idle");

		// When it's gone, a new one comes, and the model too.
		npc.there = false;
		platform.tick(2);
		assertEquals(List.of(), bones());
		platform.tick(12);
		assertEquals(true, fake(guard[0].entity()).changes.get("hidden"));
		assertEquals(BONES, bones().size());
		guard[0].remove();
		assertEquals(List.of(), platform.entities(Entity.class));
	}

	@Test
	void anNpcWithoutAHeadTurnsAround() throws Throwable {
		save("box.bbmodel", new FakeProject("free").picture(16, 16).cube("box", "-8, 0, -8", "8, 16, 8").tree("box"));
		FakeSender steve = FakeSender.player("Steve");
		steve.place = world.at(5, 64, 0);
		world.entities.add(steve.player());
		Npc[] npcs = {null, null};
		start(script -> {
			npcs[0] = script.npc(place, "Box").model("box.bbmodel").lookAtPlayers();
			npcs[1] = script.npc(place, "Robot").model("robot.bbmodel").lookAtPlayers();
		});
		platform.tick(6);
		assertEquals(-90f, fake(npcs[0].entity()).changes.get("setBodyYaw"));
		assertEquals(0f, fake(npcs[1].entity()).changes.get("setBodyYaw"));
	}

	@Test
	void onlyTheLivingGetOne() throws Throwable {
		Npc[] npcs = {null, null};
		start(script -> {
			npcs[0] = script.npc(place, "Boat", org.bukkit.entity.Minecart.class);
			npcs[1] = script.npc(place, "Bob");
		});
		assertEquals("Only an NPC that's a player or a mob can have a 3D model. Without an NPC it's model(place, \"robot.bbmodel\").",
				assertThrows(IllegalStateException.class, () -> npcs[0].model("robot.bbmodel")).getMessage());
		assertEquals("This NPC has no 3D model yet, so there are no animations. It gets one with .model(\"guard.bbmodel\").",
				assertThrows(IllegalStateException.class, () -> npcs[1].animate("wave")).getMessage());
		assertNull(fake(npcs[1].entity()).changes.get("hidden"));
	}

	@Test
	void infoCountsThem() throws Throwable {
		start(script -> {
			script.model(place, "robot.bbmodel");
			script.model(place.clone().add(new Vector(3, 0, 0)), "robot.bbmodel");
		});
		assertEquals(List.of("2 3D models"), runtime.entities().counts());
	}
}
