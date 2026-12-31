package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.scriptjava.Keyframes.Handles;
import dev.scriptjava.Keyframes.Key;
import dev.scriptjava.Keyframes.Way;
import java.util.List;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** What's between the keyframes of an animation. It has to be like in Blockbench. */
class KeyframesTest {
	private static Key key(double time, float x, Way way) {
		return new Key(time, new Vector3f(x, 0, 0), new Vector3f(x, 0, 0), way, null);
	}

	private static Keyframes keys(boolean isLoop, Key... keys) {
		return new Keyframes(List.of(keys), isLoop);
	}

	private static void assertX(double expected, Keyframes keys, double time) {
		assertEquals(expected, keys.at(time).x, 0.001, "at " + time);
	}

	@Test
	void goesStraightFromOneToTheNext() {
		// They don't have to be in order in the file.
		Keyframes keys = keys(false, key(2, 30, Way.LINEAR), key(1, 10, Way.LINEAR));
		assertX(10, keys, 0);
		assertX(10, keys, 1);
		assertX(15, keys, 1.25);
		assertX(30, keys, 2);
		assertX(30, keys, 5);
	}

	@Test
	void stepsStayUntilTheNextOne() {
		Keyframes keys = keys(false, key(0, 10, Way.STEP), key(1, 30, Way.LINEAR), key(2, 50, Way.STEP));
		assertX(10, keys, 0.99);
		assertX(30, keys, 1);
		assertX(40, keys, 1.5);
	}

	@Test
	void oneCanHaveTwoValues() {
		Key jump = new Key(1, new Vector3f(10, 0, 0), new Vector3f(100, 0, 0), Way.LINEAR, null);
		Keyframes keys = keys(false, key(0, 0, Way.LINEAR), jump, key(2, 200, Way.LINEAR));
		assertX(5, keys, 0.5);
		assertX(10, keys, 1);
		assertX(150, keys, 1.5);
		assertX(100, keys(false, jump), 3);
	}

	@Test
	void smoothOnesGoThroughAllPoints() {
		Keyframes keys = keys(false, key(0, 0, Way.SMOOTH), key(1, 10, Way.SMOOTH), key(2, 0, Way.SMOOTH), key(3, 0, Way.SMOOTH));
		assertX(10, keys, 1);
		// The curve is above the line between them: (-0 + 9 * 10 + 9 * 0 - 0) / 16.
		assertX(5.625, keys, 1.5);
		// At the ends, the last one counts twice: (-0 + 9 * 0 + 9 * 10 - 0) / 16.
		assertX(5.625, keys, 0.5);
		// One smooth one is enough.
		assertX(5.625, keys(false, key(0, 0, Way.LINEAR), key(1, 10, Way.SMOOTH), key(2, 0, Way.LINEAR)), 0.5);
	}

	@Test
	void smoothLoopsHaveNoCorner() {
		// In a loop, the last one is the first one again. What's before the first one is the one before the last one.
		Keyframes loop = keys(true, key(0, 0, Way.SMOOTH), key(1, 10, Way.SMOOTH), key(2, -10, Way.SMOOTH), key(3, 0, Way.SMOOTH));
		assertX((-(-10) + 9 * 0 + 9 * 10 - (-10)) / 16.0, loop, 0.5);
		assertX((-10 + 9 * -10 + 9 * 0 - 10) / 16.0, loop, 2.5);
	}

	@Test
	void curvesHaveHandles() {
		Handles flat = new Handles(new Vector3f(-0.5f), new Vector3f(), new Vector3f(0.5f), new Vector3f());
		Keyframes keys = keys(false, new Key(0, new Vector3f(0), new Vector3f(0), Way.BEZIER, flat), new Key(1, new Vector3f(10), new Vector3f(10), Way.BEZIER, flat));
		// It starts and ends slowly.
		assertX(5, keys, 0.5);
		assertX(0.6450, keys, 0.2);
		assertX(9.3550, keys, 0.8);
		Handles up = new Handles(new Vector3f(-0.1f), new Vector3f(), new Vector3f(1 / 3f), new Vector3f(10));
		// Without handles on the other side: 3 * 0.25 * 0.5 * 10 + 3 * 0.5 * 0.25 * 10 + 0.125 * 10, a bit later than in the middle.
		assertX(10 * (3 * 0.125 + 3 * 0.125 + 0.125), keys(false, new Key(0, new Vector3f(0), new Vector3f(0), Way.BEZIER, up), key(1, 10, Way.LINEAR)), 0.5 + 0.125);
	}
}
