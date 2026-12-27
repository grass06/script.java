package dev.scriptjava;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Reads notes, see {@link Script#melody(net.kyori.adventure.audience.Audience, String)}. */
final class Melody {
	private static final Pattern NOTE = Pattern.compile("([a-g])([#b]?)([0-9]?)");
	/** From one letter to the next one here is half a tone. */
	private static final String OCTAVE = "c d ef g a b";
	/** That's f#3. Note blocks can't be lower either. */
	private static final int LOWEST = 3 * 12 + 6;
	private static final int HIGHEST = LOWEST + 24;

	private Melody() {}

	/** @return the pitches for every moment, none for a pause. 1 is f#4 */
	static List<List<Double>> read(String notes) {
		return Stream.of(notes.strip().toLowerCase(Locale.ROOT).split("\\s+"))
				.map(moment -> moment.equals("-") ? List.<Double>of() : Stream.of(moment.split("\\+", -1)).map(Melody::pitch).toList())
				.toList();
	}

	private static double pitch(String note) {
		Matcher parts = NOTE.matcher(note);
		if (!parts.matches()) throw new IllegalArgumentException("\"" + note + "\" isn't a note. They look like c, f#, bb or c5, and - is a pause.");
		int octave = parts.group(3).isEmpty() ? 4 : Integer.parseInt(parts.group(3));
		int number = octave * 12 + OCTAVE.indexOf(parts.group(1)) + switch (parts.group(2)) {
			case "#" -> 1;
			case "b" -> -1;
			default -> 0;
		};
		if (number < LOWEST || number > HIGHEST) {
			throw new IllegalArgumentException(note + " is too " + (number < LOWEST ? "low" : "high") + ". The lowest note is f#3, and the highest one is f#5.");
		}
		return Math.pow(2, (number - LOWEST - 12) / 12.0);
	}
}
