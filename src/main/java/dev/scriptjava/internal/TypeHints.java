package dev.scriptjava.internal;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** What to do when something is of another type than the place where it goes, and about other errors that sound hard. */
final class TypeHints {
	private static final Pattern CONVERSION = Pattern.compile("(?:incompatible types: |mismatch; |; )([^;]+?) cannot be converted to ([\\w.\\[\\]]+)");
	private static final Pattern LOSSY = Pattern.compile("possible lossy conversion from (\\w+) to (\\w+)");
	private static final Pattern DIFFERENT = Pattern.compile("incomparable types: ([\\w.]+) and ([\\w.]+)");
	private static final Pattern OTHER_METHOD = Pattern.compile("(?m)^(?:method|constructor) ([\\w.]+)\\((.*?)\\) is not applicable$");
	private static final List<String> NUMBERS = List.of("byte", "short", "int", "long", "float", "double");
	private static final int MOST_METHODS = 3;

	private static final Map<String, String> CONVERSIONS = new LinkedHashMap<>();

	static {
		add("String > Component", "Put text(...) around it.");
		add("Component > String", "plain(...) makes normal text out of it.");
		add("Material > ItemStack", "Put ItemStack.of(...) around it.");
		add("ItemStack, Block, BlockState, BlockData > Material", "Put .getType() behind it.");
		add("Player, Entity, LivingEntity, Block > Location", "Put .getLocation() behind it.");
		add("Player, Entity, LivingEntity, Block, Location > World", "Put .getWorld() behind it.");
		add("Location, Player, Entity, LivingEntity > Block", "getBlock() of a location gives the block there.");
		add("Player, OfflinePlayer, CommandSender, Entity, LivingEntity, World > String", "Put .getName() behind it.");
		add("Material, EntityType, GameMode, BlockFace, Action, DamageCause > String", "Put .name() behind it.");
		add("byte, short, int, long, float, double, boolean, char > String", "Put \"\" + in front of it.");
		add("String > Player", "player(\"name\") gives the player with that name, or null.");
		add("String > World", "world(\"name\") gives the world with that name, or null.");
		add("String > int, Integer", "Integer.parseInt(...) makes a number out of text.");
		add("String > double, Double", "Double.parseDouble(...) makes a number out of text.");
		add("String > Material", "Write Material.STONE, or Material.matchMaterial(...) for a name.");
		add("Player, OfflinePlayer, Entity, LivingEntity > UUID", "Put .getUniqueId() behind it.");
		add("String > UUID", "UUID.fromString(...) makes an id out of text.");
		add("OfflinePlayer > Player", "getPlayer() gives the player, or null when they aren't online.");
		add("Collection > List", "Put List.copyOf(...) around it.");
	}

	private TypeHints() {}

	private static void add(String types, String hint) {
		String[] both = types.split(" > ");
		for (String from : both[0].split(", ")) for (String to : both[1].split(", ")) CONVERSIONS.put(from + " > " + to, hint);
	}

	/**
	 * @param error what the compiler calls it, like "prob.found.req"
	 * @param message all its lines
	 * @param at the place in the file
	 * @return whole sentences, or "" when there's nothing to add
	 */
	static String of(String error, String message, BareCode code, int at) {
		String clean = CompilerMessage.withoutDetails(message.lines().map(String::strip).collect(Collectors.joining("\n")));
		return switch (error) {
			case "prob.found.req" -> conversion(clean, code, at);
			case "cant.apply.symbol", "cant.apply.symbols", "cant.apply.diamond.1" -> arguments(error, clean, code, at);
			case "incomparable.types" -> comparison(clean);
			case "operator.cant.be.applied.1" -> clean.contains("'=='") && clean.contains("type: java.lang.String") ? "One of them is text, and the other one isn't." : "";
			case "non-static.cant.be.ref" -> notStatic(code, at);
			case "already.defined" -> "Take another name for this one.";
			case "var.might.not.have.been.initialized" -> "Give it something from the start, like 0 or null.";
			case "cant.ref.non.effectively.final.var" -> "Make it a field of the class, or use vars.";
			case "unreported.exception.need.to.catch.or.throw" -> code.isInLambda(at)
					? "Use a normal for loop here, or put try { ... } catch (Exception e) { ... } around it."
					: "Write throws Exception behind the brackets of the method.";
			case "does.not.override.abstract" -> clean.contains(" load() ") ? "A script needs public void load() { ... }" : "";
			case "override.weaker.access" -> "Write public in front of it.";
			case "method.does.not.override.superclass" -> code.code().substring(at).matches("(?s).{0,80}?\\bon(?:Enable|Load)\\s*\\(.*") ? "In scripts it's load()."
					: code.code().substring(at).matches("(?s).{0,80}?\\bonDisable\\s*\\(.*") ? "In scripts it's unload()." : "";
			default -> "";
		};
	}

	/**
	 * How to get from one type to another, like "Put .getName() behind event.getPlayer()."
	 *
	 * @param expression what has the first type
	 * @return "" when there's no simple way
	 */
	static String conversion(String from, String to, String expression) {
		return CONVERSIONS.getOrDefault(from + " > " + to, "").replaceFirst("\\bit\\.$", Matcher.quoteReplacement(expression + "."));
	}

	private static String conversion(String message, BareCode code, int at) {
		boolean isAssigned = code.charAt(at) == '=' && code.charAt(at + 1) != '=';
		for (Matcher found = CONVERSION.matcher(message); found.find();) {
			String from = shortName(found.group(1));
			String to = shortName(found.group(2));
			if (to.equals("boolean") && isAssigned) return from.equals("String") ? "One = sets it. To compare text, write a.equals(b)." : "One = sets it. To compare, write ==.";
			if (to.equals("Player") && List.of("CommandSender", "Entity", "LivingEntity", "HumanEntity", "Projectile", "ProjectileSource").contains(from)
					|| to.equals("LivingEntity") && from.equals("Entity")) return notEvery(from, to, code.expressionAt(at));
			String hint = CONVERSIONS.get(from + " > " + to);
			if (hint != null) return hint;
		}
		Matcher lossy = LOSSY.matcher(message);
		if (!lossy.find()) return "";
		String from = lossy.group(1);
		String to = lossy.group(2);
		if (to.equals("float")) return "Put an f behind the number, like 0.5f, or (float) in front of it.";
		boolean cutsOff = NUMBERS.indexOf(from) > NUMBERS.indexOf("long") && NUMBERS.indexOf(to) <= NUMBERS.indexOf("long");
		return cutsOff ? "(" + to + ") (...) around it cuts off what's behind the point." : "Use " + from + " instead of " + to + ", or put (" + to + ") in front of it.";
	}

	/** For something that's only sometimes of the better type. */
	static String notEvery(String from, String to, String expression) {
		if (from.equals("CommandSender")) return "Use playerCommand(...) instead of command(...), then it's always a player.";
		if (from.equals("OfflinePlayer")) return CONVERSIONS.get("OfflinePlayer > Player");
		String name = to.equals("Player") ? "player" : "living";
		return "Not every " + from + " is a " + to + ". Check it first: if (" + expression + " instanceof " + to + " " + name + ") { ... }";
	}

	/** About a method that's there, but not for these arguments. */
	private static String arguments(String error, String message, BareCode code, int at) {
		int open = code.code().indexOf('(', at);
		int close = open < 0 ? -1 : code.closeOf(open);
		if (close < 0) return "";
		List<String> given = code.arguments(open, close);
		boolean hasCode = given.stream().anyMatch(argument -> argument.contains("->"));
		if (!hasCode || message.contains("incompatible parameter types in lambda expression")) {
			String right = ScriptMethods.withCode(code.nameBefore(open), code.isAfterDot(open), given.stream().filter(argument -> !argument.contains("->")).toList());
			if (right != null) return "It's used like this: " + right;
		}
		String conversion = conversion(message, code, at);
		if (!conversion.isEmpty() || !error.equals("cant.apply.symbols")) return conversion;

		List<List<String>> others = OTHER_METHOD.matcher(message).results().map(method -> parameters(method.group(2))).distinct().toList();
		int nearest = others.stream().mapToInt(other -> Math.abs(other.size() - given.size())).min().orElse(0);
		String name = code.nameBefore(open);
		List<String> fitting = others.stream().filter(other -> Math.abs(other.size() - given.size()) == nearest)
				.map(other -> name + "(" + String.join(", ", other) + ")").distinct().limit(MOST_METHODS).toList();
		return fitting.isEmpty() ? "" : "There's " + (fitting.size() == 1 ? fitting.getFirst()
				: String.join(", ", fitting.subList(0, fitting.size() - 1)) + " and " + fitting.getLast()) + ".";
	}

	private static List<String> parameters(String all) {
		return all.isEmpty() ? List.of() : Arrays.stream(all.split(",")).map(TypeHints::shortName).toList();
	}

	private static String comparison(String message) {
		Matcher different = DIFFERENT.matcher(message);
		if (!different.find()) return "";
		List<String> both = List.of(shortName(different.group(1)), shortName(different.group(2)));
		if (both.contains("Material")) {
			for (String other : List.of("ItemStack", "Block", "BlockState", "BlockData")) if (both.contains(other)) return "Put .getType() behind the " + other + ".";
		}
		return both.contains("String") ? "Only text can be the same as text." : "";
	}

	/** Player.getName() instead of player.getName(). */
	private static String notStatic(BareCode code, int at) {
		String type = code.nameBefore(at);
		if (code.charAt(at) != '.' || type.isEmpty() || !Character.isUpperCase(type.charAt(0))) return "";
		return type + " is only the type. Use a variable, like " + Character.toLowerCase(type.charAt(0)) + type.substring(1) + ".";
	}

	private static String shortName(String type) {
		return type.strip().replaceAll("\\b(?:[a-z_]\\w*\\.)+(?=[A-Z])", "").replaceAll("^.*\\.(?=[A-Z]\\w*$)", "");
	}
}
