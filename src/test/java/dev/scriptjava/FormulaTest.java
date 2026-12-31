package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.Formula.UnreadableException;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Formulas like people write them in animations. */
class FormulaTest {
	private static double at(double time, String text) throws UnreadableException {
		return Formula.read(text, Map.of()).at(time);
	}

	@Test
	void timeMakesWaves() throws UnreadableException {
		String breathing = "-2.5 * math.cos(q.anim_time * 360 / 3) - 2.5";
		assertEquals(-5, at(0, breathing), 1e-6);
		assertEquals(0, at(1.5, breathing), 1e-6);
		assertEquals(-5, at(3, breathing), 1e-6);
		assertEquals(5, at(1, "Math.Sin(Query.Life_Time * 90) * 5"), 1e-6);
		assertEquals(-30, at(1.5, "-math.sin(q.anim_time * 180 / 3) * 30"), 1e-6);
	}

	@Test
	void whatComesFirst() throws UnreadableException {
		assertEquals(7, at(0, "1 + 2 * 3"));
		assertEquals(9, at(0, "(1 + 2) * 3"));
		assertEquals(2, at(0, "8 / 2 / 2"));
		assertEquals(-3, at(0, "2 - 4 - 1"));
		assertEquals(3, at(0, "2 --1"));
		assertEquals(-0.625, at(0, "-10 / 16"));
		assertEquals(1, at(0, "1 + 1 == 2 && 3 > 2 || 0"));
		assertEquals(0, at(0, "!(2 >= 1)"));
		assertEquals(0.0015, at(0, "1.5e-3"), 1e-9);
		assertEquals(5, at(0, "0 ? 3 : 1 ? 5 : 7"));
		assertEquals(0, at(0, "0 ? 3"));
	}

	@Test
	void itCanHaveSeveralLines() throws UnreadableException {
		// The arms of someone who does the floss.
		String arm = """
				v.freq = 1;
				v.mag = 45;
				v.balloon = 1;
				v.offset = 0;
				v.time_offset = 1.25;

				v.time = q.life_time > 2 ? q.life_time + 1 : q.life_time;

				v.v = math.atan(v.balloon * math.sin((v.time + v.time_offset) * 180 * v.freq)) / math.atan(v.balloon) * v.mag + v.offset;

				v.a = 0;
				v.b = v.v;
				v.k = 22.5;

				v.h = math.clamp(0.5 + (0.5 * (v.a - v.b) / v.k), 0, 1);
				v.v = math.lerp(v.a, v.b, v.h) - (v.k * v.h * (1 - v.h));
				v.v = v.v;

				return 22.5 + v.v * (q.life_time < 1 || q.life_time > 2);
				""";
		assertEquals(22.5 - 35.26, at(0, arm), 0.1);
		assertEquals(22.5, at(1.5, arm), 1e-6);
		assertEquals(6, at(0, "t.a = 2; temp.b = 3; t.a * t.b;"));
		assertEquals(0, at(0, "v.a = 2"));
	}

	@Test
	void namesOfTheProjectAreKnown() throws UnreadableException {
		Map<String, Formula> known = Map.of("degrees", Formula.of(180), "query.ground_speed", Formula.of(2));
		assertEquals(30, Formula.read("60 * math.sin(query.anim_time / 0.5 * degrees / 6)", known).at(0.5), 1e-6);
		assertEquals(2, Formula.read("q.ground_speed ?? 7", known).at(0));
		// Nobody knows this one.
		assertEquals(7, Formula.read("v.speed ?? 7", known).at(0));
		assertEquals(3, Formula.read("3 + query.get_equipped_item_name(0, 1)", known).at(0));
	}

	@Test
	void allCalculations() throws UnreadableException {
		assertEquals(45, at(0, "math.atan2(1, 1)"), 1e-6);
		assertEquals(90, at(0, "math.asin(1)"), 1e-6);
		assertEquals(3, at(0, "math.max(math.min(5, 3), math.floor(2.9))"));
		assertEquals(1.5, at(0, "math.mod(7.5, 3)"));
		assertEquals(-2, at(0, "math.trunc(-2.9)"));
		assertEquals(3, at(0, "math.round(2.5)"));
		assertEquals(0.5, at(0, "math.hermite_blend(0.5)"));
		assertEquals(360, at(0, "math.lerprotate(350, 10, 0.5)"), 1e-6);
		assertEquals(0.25, at(0, "math.inverse_lerp(10, 20, 12.5)"));
		assertEquals(Math.PI, at(0, "math.pi"));
		double number = at(0, "math.random(3, 4)");
		assertTrue(number >= 3 && number <= 4);
	}

	@Test
	void whatIsNoNumberIsNothing() throws UnreadableException {
		assertEquals(0, at(0, "1 / 0"));
		assertEquals(0, at(0, "math.sqrt(-1)"));
	}

	@Test
	void someAreAlwaysTheSame() throws UnreadableException {
		assertTrue(Formula.read("math.sin(30) * 40 / 16", Map.of()).isFixed());
		assertFalse(Formula.read("query.anim_time", Map.of()).isFixed());
		assertFalse(Formula.read("math.random(0, 1)", Map.of()).isFixed());
		Formula shaking = Formula.read("math.random(0, 100)", Map.of());
		assertNotEquals(shaking.at(0), shaking.at(0));
	}

	@Test
	void whatItCantReadIsSaid() {
		for (String broken : new String[] {"", ";", "math.sin(", "1 +", "2 3", "'name'", "math.nothing(1)", "math.pow(2)", "loop(10, {v.x = 1;})", "* 2", "(1"}) {
			assertThrows(UnreadableException.class, () -> at(0, broken), broken);
		}
		assertEquals("math.magic(query.anim_time * 1234567890, query.anim_time * 1...", assertThrows(UnreadableException.class,
				() -> at(0, "math.magic(query.anim_time * 1234567890,\nquery.anim_time * 1234567890)")).getMessage());
	}
}
