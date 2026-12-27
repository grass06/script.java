package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.bukkit.Sound;
import org.junit.jupiter.api.Test;

/** Notes one after the other. */
class MelodyTest extends RunningScriptTest {
	private final FakeSender steve = FakeSender.player("Steve");

	private static String pitches(String notes) {
		return Melody.read(notes).stream()
				.map(moment -> moment.isEmpty() ? "-" : moment.stream().map(pitch -> String.format(Locale.ROOT, "%.3f", pitch)).collect(Collectors.joining("+")))
				.collect(Collectors.joining(" "));
	}

	private static String error(String notes) {
		return assertThrows(IllegalArgumentException.class, () -> Melody.read(notes)).getMessage();
	}

	private static String harp(double pitch) {
		return "sound block.note_block.harp 1.0 " + pitch + " from Steve";
	}

	@Test
	void notesHaveNames() {
		assertEquals("0.707 0.794 0.891 0.944 1.059 1.189 1.335", pitches("c d e f g a b"));
		assertEquals("0.500 1.000 2.000", pitches("f#3 f#4 f#5"));
		assertEquals("0.749 0.749 1.260 1.260 1.335 1.335", pitches("c# db bb a# b cb5"));
		assertEquals("0.707 1.414", pitches(" C4\n\t\tC5\n"));
	}

	@Test
	void pausesAndChords() {
		assertEquals("0.707 - - 0.707+0.891+1.059 -", pitches("c - - c+e+g -"));
	}

	@Test
	void whatIsntANote() {
		assertEquals("\"h\" isn't a note. They look like c, f#, bb or c5, and - is a pause.", error("c h"));
		assertEquals("\"\" isn't a note. They look like c, f#, bb or c5, and - is a pause.", error("c+ e"));
		assertEquals("\"\" isn't a note. They look like c, f#, bb or c5, and - is a pause.", error(" "));
		assertEquals("f3 is too low. The lowest note is f#3, and the highest one is f#5.", error("f3"));
		assertEquals("g5 is too high. The lowest note is f#3, and the highest one is f#5.", error("G5"));
	}

	@Test
	void theyComeOneAfterTheOther() throws Throwable {
		Task[] melody = {null};
		start(script -> melody[0] = script.melody(steve.player(), "f#3 - f#4+f#5 f#3"));
		platform.tick(1);
		assertEquals(List.of(harp(0.5)), steve.shown);
		platform.tick(7);
		assertEquals(1, steve.shown.size());
		platform.tick(1);
		assertEquals(List.of(harp(0.5), harp(1), harp(2)), steve.shown);
		assertFalse(melody[0].isCancelled());
		platform.tick(4);
		assertEquals(4, steve.shown.size());
		assertTrue(melody[0].isCancelled());
	}

	@Test
	void fasterAndWithAnotherSound() throws Throwable {
		start(script -> {
			script.melody(steve.player(), "f#4 f#4", 1);
			script.melody(steve.player(), "f#4", 1, Sound.ENTITY_CAT_AMBIENT);
		});
		platform.tick(2);
		assertEquals(List.of(harp(1), "sound entity.cat.ambient 1.0 1.0 from Steve", harp(1)), steve.shown);
	}

	@Test
	void atAPlaceEveryoneNearHearsIt() throws Throwable {
		FakeWorld world = new FakeWorld("world");
		start(script -> {
			script.melody(world.at(1, 2, 3), "f#3");
			script.melody(world.at(4, 5, 6), "f#5", 2);
			script.melody(world.at(7, 8, 9), "f#4", 2, Sound.BLOCK_NOTE_BLOCK_BELL);
		});
		platform.tick(5);
		assertEquals(3, world.sounds.size());
		assertTrue(world.sounds.get(0).endsWith(" 1.0 0.5 at 1 2 3"), world.sounds.get(0));
		assertTrue(world.sounds.get(1).endsWith(" 1.0 2.0 at 4 5 6"), world.sounds.get(1));
		assertTrue(world.sounds.get(2).endsWith(" 1.0 1.0 at 7 8 9"), world.sounds.get(2));
	}

	@Test
	void itStops() throws Throwable {
		Task[] melody = {null};
		TestScript script = start(it -> melody[0] = it.melody(steve.player(), "c d e f g"));
		platform.tick(1);
		melody[0].cancel();
		platform.tick(20);
		assertEquals(1, steve.shown.size());
		script.melody(steve.player(), "c d e f g");
		platform.tick(1);
		runtime.close();
		platform.tick(20);
		assertEquals(2, steve.shown.size());
	}

	@Test
	void mistakesAreFoundBeforeItStarts() throws Throwable {
		TestScript script = start(_ -> {});
		assertThrows(IllegalArgumentException.class, () -> script.melody(steve.player(), "c d x"));
		platform.tick(20);
		assertEquals(List.of(), steve.shown);
	}
}
