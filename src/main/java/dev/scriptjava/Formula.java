package dev.scriptjava;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleBinaryOperator;
import java.util.function.DoubleUnaryOperator;
import java.util.function.ToDoubleFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A number in an animation that can change all the time, like {@code math.sin(query.anim_time * 90) * 5}. Blockbench calls that
 * Molang. What only Minecraft's Bedrock Edition knows about a mob is 0, like in Blockbench.
 */
final class Formula {
	/** Has the beginning of the formula. */
	static final class UnreadableException extends Exception {
		private static final int LONGEST = 60;

		private UnreadableException(String formula) {
			super(formula.length() > LONGEST ? formula.substring(0, LONGEST).strip() + "..." : formula);
		}
	}

	/** Something that's a number at every moment. */
	private interface Part {
		double in(Moment moment);
	}

	/** @param said what the formula itself gave a name, like "variable.speed" */
	private record Moment(double time, Map<String, Double> said) {}

	/** @param known what the project says that it is, or null */
	private record Name(String name, Formula known) implements Part {
		boolean isKnown(Moment moment) {
			return known != null || moment.said.containsKey(name);
		}

		@Override
		public double in(Moment moment) {
			Double said = moment.said.get(name);
			return said != null ? said : known == null ? 0 : known.all.in(moment);
		}
	}

	/** @param count how many numbers it needs */
	private record Calculation(int count, ToDoubleFunction<double[]> code) {}

	private static final Pattern PIECE = Pattern.compile("\\G\\s*((?:\\d+\\.?\\d*|\\.\\d+)(?:e[+-]?\\d+)?|[a-z_][\\w.]*|==|!=|<=|>=|&&|\\|\\||\\?\\?|[-+*/()<>!?:,;=])\\s*");
	private static final Map<Character, String> SHORT = Map.of('q', "query", 'v', "variable", 't', "temp", 'c', "context");
	/** What's calculated last comes first. */
	private static final List<Map<String, DoubleBinaryOperator>> OPERATORS = List.of(
			Map.of("||", (a, b) -> number(a != 0 || b != 0)),
			Map.of("&&", (a, b) -> number(a != 0 && b != 0)),
			Map.of("==", (a, b) -> number(a == b), "!=", (a, b) -> number(a != b), "<", (a, b) -> number(a < b), "<=", (a, b) -> number(a <= b),
					">", (a, b) -> number(a > b), ">=", (a, b) -> number(a >= b)),
			Map.of("+", Double::sum, "-", (a, b) -> a - b),
			Map.of("*", (a, b) -> a * b, "/", (a, b) -> a / b));
	private static final Map<String, Calculation> MATH = new HashMap<>();

	static {
		one("abs", Math::abs);
		one("sign", Math::signum);
		one("floor", Math::floor);
		one("ceil", Math::ceil);
		one("round", Math::round);
		one("trunc", number -> (long) number);
		one("sqrt", Math::sqrt);
		one("exp", Math::exp);
		one("ln", Math::log);
		one("sin", degrees -> Math.sin(Math.toRadians(degrees)));
		one("cos", degrees -> Math.cos(Math.toRadians(degrees)));
		one("asin", number -> Math.toDegrees(Math.asin(number)));
		one("acos", number -> Math.toDegrees(Math.acos(number)));
		one("atan", number -> Math.toDegrees(Math.atan(number)));
		one("hermite_blend", number -> number * number * (3 - 2 * number));
		one("min_angle", Formula::shortest);
		two("atan2", (y, x) -> Math.toDegrees(Math.atan2(y, x)));
		two("pow", Math::pow);
		two("min", Math::min);
		two("max", Math::max);
		two("mod", (a, b) -> a % b);
		two("copy_sign", Math::copySign);
		two("random", (low, high) -> low + (high - low) * ThreadLocalRandom.current().nextDouble());
		two("random_integer", (low, high) -> Math.floor(low + (high - low + 1) * ThreadLocalRandom.current().nextDouble()));
		three("clamp", numbers -> Math.max(numbers[1], Math.min(numbers[2], numbers[0])));
		three("lerp", numbers -> numbers[0] + (numbers[1] - numbers[0]) * numbers[2]);
		three("lerprotate", numbers -> numbers[0] + shortest(numbers[1] - numbers[0]) * numbers[2]);
		three("inverse_lerp", numbers -> (numbers[2] - numbers[0]) / (numbers[1] - numbers[0]));
	}

	private static void one(String name, DoubleUnaryOperator code) {
		MATH.put(name, new Calculation(1, numbers -> code.applyAsDouble(numbers[0])));
	}

	private static void two(String name, DoubleBinaryOperator code) {
		MATH.put(name, new Calculation(2, numbers -> code.applyAsDouble(numbers[0], numbers[1])));
	}

	private static void three(String name, ToDoubleFunction<double[]> code) {
		MATH.put(name, new Calculation(3, code));
	}

	private static double number(boolean isTrue) {
		return isTrue ? 1 : 0;
	}

	/** The same direction, from -180 to 180. */
	private static double shortest(double degrees) {
		return degrees - 360 * Math.round(degrees / 360);
	}

	private final Part all;
	private final boolean isFixed;

	private Formula(Part all, boolean isFixed) {
		this.all = all;
		this.isFixed = isFixed;
	}

	static Formula of(double number) {
		return new Formula(_ -> number, true);
	}

	/** @param known what the project says about names, like "speed" */
	static Formula read(String text, Map<String, Formula> known) throws UnreadableException {
		return new Reader(text, known).read();
	}

	/** Whether it's always the same number. */
	boolean isFixed() {
		return isFixed;
	}

	/** @param time how many seconds of the animation are over */
	double at(double time) {
		double number = all.in(new Moment(time, new HashMap<>()));
		return Double.isFinite(number) ? number : 0;
	}

	private static final class Reader {
		private final String text;
		private final Map<String, Formula> known;
		private final List<String> pieces = new ArrayList<>();
		private int next;
		private boolean isFixed = true;

		private Reader(String text, Map<String, Formula> known) throws UnreadableException {
			this.text = text.strip().replaceAll("\\s+", " ");
			this.known = known;
			Matcher found = PIECE.matcher(this.text.toLowerCase(Locale.ROOT));
			int end = 0;
			while (found.find()) {
				pieces.add(found.group(1));
				end = found.end();
			}
			if (end < this.text.length()) throw unreadable();
		}

		private UnreadableException unreadable() {
			return new UnreadableException(text);
		}

		private boolean take(String piece) {
			if (next == pieces.size() || !pieces.get(next).equals(piece)) return false;
			next++;
			return true;
		}

		private void need(String piece) throws UnreadableException {
			if (!take(piece)) throw unreadable();
		}

		/** There can be several lines, and the last one is the result. */
		private Formula read() throws UnreadableException {
			List<Part> lines = new ArrayList<>();
			while (next < pieces.size()) {
				if (take(";")) continue;
				boolean isResult = take("return");
				lines.add(line());
				if (isResult) break;
				if (next < pieces.size()) need(";");
			}
			if (lines.isEmpty()) throw unreadable();
			return new Formula(moment -> {
				double last = 0;
				for (Part line : lines) last = line.in(moment);
				return last;
			}, isFixed);
		}

		private Part line() throws UnreadableException {
			if (next + 1 == pieces.size() || !pieces.get(next + 1).equals("=")) return choice();
			String name = full(pieces.get(next));
			next += 2;
			Part value = choice();
			return moment -> {
				moment.said.put(name, value.in(moment));
				return 0;
			};
		}

		/** Like "a ? b : c". */
		private Part choice() throws UnreadableException {
			Part first = operators(0);
			if (take("??")) {
				Part otherwise = choice();
				return moment -> first instanceof Name name && !name.isKnown(moment) ? otherwise.in(moment) : first.in(moment);
			}
			if (!take("?")) return first;
			Part yes = choice();
			Part no = take(":") ? choice() : _ -> 0;
			return moment -> first.in(moment) != 0 ? yes.in(moment) : no.in(moment);
		}

		private Part operators(int level) throws UnreadableException {
			if (level == OPERATORS.size()) return single();
			Part found = operators(level + 1);
			while (next < pieces.size() && OPERATORS.get(level).containsKey(pieces.get(next))) {
				DoubleBinaryOperator operator = OPERATORS.get(level).get(pieces.get(next++));
				Part left = found;
				Part right = operators(level + 1);
				found = moment -> operator.applyAsDouble(left.in(moment), right.in(moment));
			}
			return found;
		}

		private Part single() throws UnreadableException {
			if (next == pieces.size()) throw unreadable();
			String piece = pieces.get(next++);
			switch (piece) {
				case "+" -> {
					return single();
				}
				case "-" -> {
					Part rest = single();
					return moment -> -rest.in(moment);
				}
				case "!" -> {
					Part rest = single();
					return moment -> number(rest.in(moment) == 0);
				}
				case "(" -> {
					Part inside = choice();
					need(")");
					return inside;
				}
				default -> {
					if (piece.matches("[\\d.].*")) {
						double number = Double.parseDouble(piece);
						return _ -> number;
					}
					if (!piece.matches("\\w.*")) throw unreadable();
					return named(full(piece), take("(") ? numbers() : List.of());
				}
			}
		}

		private List<Part> numbers() throws UnreadableException {
			List<Part> found = new ArrayList<>();
			if (take(")")) return found;
			do found.add(choice());
			while (take(","));
			need(")");
			return found;
		}

		/** Many only write the first letter, like in "q.anim_time". */
		private static String full(String name) {
			String start = name.length() > 1 && name.charAt(1) == '.' ? SHORT.get(name.charAt(0)) : null;
			return start == null ? name : start + name.substring(1);
		}

		private Part named(String name, List<Part> numbers) throws UnreadableException {
			if (name.startsWith("math.")) return math(name.substring("math.".length()), numbers);
			if (name.equals("true") || name.equals("false")) return _ -> number(name.equals("true"));
			isFixed = false;
			return switch (name) {
				case "query.anim_time", "query.life_time" -> Moment::time;
				case "query.time_stamp" -> moment -> Math.floor(moment.time * 20);
				case "query.delta_time" -> _ -> 0.05;
				default -> new Name(name, known.get(name));
			};
		}

		private Part math(String name, List<Part> numbers) throws UnreadableException {
			if (name.equals("pi")) return _ -> Math.PI;
			Calculation calculation = MATH.get(name);
			if (calculation == null || calculation.count > numbers.size()) throw unreadable();
			if (name.startsWith("random")) isFixed = false;
			return moment -> calculation.code.applyAsDouble(numbers.stream().mapToDouble(number -> number.in(moment)).toArray());
		}
	}
}
