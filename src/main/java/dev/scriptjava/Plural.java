package dev.scriptjava;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** Puts words together the way people write them. */
final class Plural {
	private Plural() {}

	/** "1 second", but "2 seconds". */
	static String of(long amount, String what) {
		return amount + " " + what + (amount == 1 ? "" : "s");
	}

	/** Like "2" and "2.5", with two digits behind the point at most. */
	static String number(double number) {
		return Double.isFinite(number) ? BigDecimal.valueOf(number).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() : "" + number;
	}

	/** "a", "a or b", and "a, b or c". */
	static String list(List<String> things, String lastWord) {
		if (things.size() < 2) return String.join("", things);
		return String.join(", ", things.subList(0, things.size() - 1)) + " " + lastWord + " " + things.getLast();
	}
}
