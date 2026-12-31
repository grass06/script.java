package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.Posture.Placed;
import java.util.List;
import java.util.Locale;
import org.bukkit.NamespacedKey;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Where the bones of a model are while animations play. */
class PostureTest {
	private static final Posture.Stance STILL = new Posture.Stance(0, 0, 0, 0, 1);

	private Posture robot;

	@BeforeEach
	void setUp() {
		robot = new Posture(Blockbench.read(PackFile.of("robot.bbmodel", FakeProject.robot().bytes()), _ -> null).blueprint());
	}

	private static String numbers(Vector3f numbers) {
		StringBuilder text = new StringBuilder();
		for (int i = 0; i < 3; i++) text.append(String.format(Locale.ROOT, "%.2f", numbers.get(i)).replaceAll("\\.?0+$", "").replaceAll("^-0$", "0")).append(' ');
		return text.toString().trim();
	}

	/** Where a bone is, and where its front looks to. */
	private static String text(Placed bone) {
		return numbers(bone.at()) + " / " + numbers(bone.turn().transform(new Vector3f(0, 0, -1)));
	}

	/** How far an arm is turned around x. */
	private long leftArm(long now) {
		return Math.round(Math.toDegrees(robot.at(now, STILL).get(3).turn().getEulerAnglesXYZ(new Vector3f()).x));
	}

	@Test
	void withoutAnimationsItIsLikeInBlockbench() {
		List<Placed> bones = robot.at(0, STILL);
		assertEquals(List.of("0 0 0 / 0 0 -1", "0 12 0 / 0 0 -1", "0 24 0 / 0 0 -1", "6 22 0 / 0 0 -1", "-6 22 0 / 0 0 -1"), bones.stream().map(PostureTest::text).toList());
		assertEquals("1 1 1", numbers(bones.getFirst().size()));
	}

	@Test
	void itLooksWhereTheMobLooks() {
		// To the west. The front of a model is the north, and in the game a turn of 0 looks to the south, so that's a quarter turn to the right.
		List<Placed> bones = robot.at(0, new Posture.Stance(90, 0, 0, 0, 1));
		assertEquals("0 24 0 / 1 0 0", text(bones.get(2)));
		assertEquals("0 22 6 / 1 0 0", text(bones.get(3)));
		// Only the head looks around.
		bones = robot.at(0, new Posture.Stance(0, 90, 0, 0, 1));
		assertEquals("0 12 0 / 0 0 -1", text(bones.get(1)));
		assertEquals("0 24 0 / 1 0 0", text(bones.get(2)));
		bones = robot.at(0, new Posture.Stance(0, 0, 90, 0, 1));
		assertEquals("0 24 0 / 0 -1 0", text(bones.get(2)));
	}

	@Test
	void itCanBeBiggerAndFallOver() {
		assertEquals("12 44 0 / 0 0 -1", text(robot.at(0, new Posture.Stance(0, 0, 0, 0, 2)).get(3)));
		assertEquals("2 2 2", numbers(robot.at(0, new Posture.Stance(0, 0, 0, 0, 2)).get(3).size()));
		assertEquals("-22 6 0 / 0 0 -1", text(robot.at(0, new Posture.Stance(0, 0, 0, 90, 1)).get(3)));
	}

	@Test
	void whatHangsOnABoneMovesWithIt() {
		robot.play(robot.blueprint.movement("sleep"), true, 0);
		List<Placed> bones = robot.at(20, STILL);
		assertEquals("0 12 0 / 0 1 0", text(bones.get(1)));
		assertEquals("0 12 12 / 0 1 0", text(bones.get(2)));
		assertEquals("6 12 10 / 0 1 0", text(bones.get(3)));
		// It stays like that.
		assertEquals("0 12 12 / 0 1 0", text(robot.at(1000, STILL).get(2)));
	}

	@Test
	void theUsualOnesGoOnAndOn() {
		robot.at(0, STILL);
		robot.usual("walk", 0);
		// The first moments are from standing still.
		assertEquals(-12, leftArm(2), 1);
		assertEquals(0, leftArm(5));
		assertEquals(40, leftArm(10));
		assertEquals(-40, leftArm(20));
		assertEquals(40, leftArm(30));
		robot.usual("walk", 31);
		assertEquals(-40, leftArm(40), "it didn't start again");
		robot.usual("fly", 40);
		assertEquals(-20, leftArm(42), 1);
		assertEquals(0, leftArm(44), "it can't do that");
	}

	@Test
	void anActionIsOnTopOfTheUsualOnes() {
		robot.usual("walk", 0);
		robot.play(robot.blueprint.movement("wave"), true, 10);
		assertTrue(robot.isBusy(15));
		assertEquals(160, leftArm(20));
		// The other arm still walks.
		assertEquals(40, Math.round(Math.toDegrees(robot.at(20, STILL).get(4).turn().getEulerAnglesXYZ(new Vector3f()).x)));
		assertFalse(robot.isBusy(30));
		// Then it goes back, and not at once.
		robot.at(30, STILL);
		assertTrue(leftArm(31) > 100, () -> "" + leftArm(31));
		assertEquals(-40, leftArm(40));
	}

	/** Someone who just appears would be there with arms and legs for a moment, and then grow out of the ground. */
	@Test
	void theFirstOneStartsRightAway() {
		robot.play(robot.blueprint.movement("walk"), false, 0);
		assertEquals(-40, leftArm(0));
	}

	/** What's heard from one moment to another one, 2 ticks at a time like in the world. */
	private String heard(long from, long to) {
		StringBuilder all = new StringBuilder();
		for (long now = from; now < to; now += 2) for (NamespacedKey sound : robot.heard(now, now + 2)) all.append(now).append(' ').append(sound.getKey()).append(", ");
		return all.toString();
	}

	@Test
	void soundsAreHeardAtTheirMoment() {
		robot = new Posture(Blockbench.read(PackFile.of("robot.bbmodel", FakeProject.robot()
				.animation("stomp", "once", 1, FakeProject.sounds("0 start", "0.55 stomp", "1 end"))
				.animation("fall", "hold", 0.5, FakeProject.sounds("0.5 bump"))
				.animation("spin", "loop", 0.75, FakeProject.sounds("0 whirr", "0.75 click"))
				.animation("pose", "hold", 0, FakeProject.sounds("0 tada")).bytes()), _ -> null, NamespacedKey::minecraft).blueprint());
		robot.play(robot.blueprint.movement("stomp"), true, 10);
		assertEquals("10 start, 20 stomp, 28 end, ", heard(10, 60));
		robot.play(robot.blueprint.movement("fall"), true, 60);
		assertEquals("68 bump, ", heard(60, 200));
		robot.play(robot.blueprint.movement("pose"), true, 200);
		assertEquals("200 tada, ", heard(200, 300));
		robot.stop(300);
		robot.usual("spin", 300);
		// It's 15 ticks long, so the first time it starts again in the middle of 2 ticks.
		assertEquals("300 whirr, 314 whirr, 314 click, 328 click, 330 whirr, ", heard(300, 340));
	}

	@Test
	void anActionCanBeStopped() {
		robot.play(robot.blueprint.movement("sleep"), true, 0);
		assertTrue(robot.isBusy(1000));
		robot.stop(1000);
		assertFalse(robot.isBusy(1000));
		assertEquals("0 12 0 / 0 0 -1", text(robot.at(1004, STILL).get(1)));
	}

	@Test
	void whatHappensByItselfWaits() {
		robot.play(robot.blueprint.movement("wave"), true, 0);
		robot.react("attack", 5);
		assertEquals(160, leftArm(10));
		robot.react("attack", 25);
		assertTrue(robot.isBusy(30));
		robot.react("wave", 30);
		assertEquals(160, leftArm(40), "the next one is more important");
		robot.react("fly", 41);
		assertTrue(robot.isBusy(45));
	}

	@Test
	void turnsTakeTheShortWay() {
		Quaternionf before = robot.at(0, STILL).get(3).turn();
		robot.play(robot.blueprint.movement("wave"), true, -10);
		robot.at(0, STILL);
		robot.stop(0);
		assertTrue(leftArm(1) > leftArm(2) && leftArm(2) > leftArm(3), () -> leftArm(1) + " " + leftArm(2) + " " + leftArm(3));
		assertEquals(1, Math.abs(before.dot(robot.at(4, STILL).get(3).turn())), 1e-5);
	}
}
