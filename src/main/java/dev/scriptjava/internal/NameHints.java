package dev.scriptjava.internal;

import dev.scriptjava.Script;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

/** Finds out what someone meant with a name that isn't there. */
final class NameHints {
	private static final Pattern SYMBOL = Pattern.compile("symbol: +(class|variable|method) (?:<.*?>)?(\\w+)");
	private static final Pattern LOCATION = Pattern.compile("location: +(?:variable \\w+ of type|package|@?\\w+) (.+)");
	/** Where a class or a method gets something a name: {@code int coins =}, {@code (Player other)} and {@code event ->}. */
	private static final Pattern OWN_NAME = Pattern.compile("(?<=[\\w>\\]]\\s{1,9})(\\w+)\\s*(?:[=;,):]|$)|(\\w+)\\s*->|\\(\\s*(\\w+)\\s*,\\s*(\\w+)\\s*\\)\\s*->");
	private static final Pattern OWN_TYPE = Pattern.compile("\\b(?:class|interface|enum|record)\\s+(\\w+)");
	/** Around code for an event, up to where the code starts. */
	private static final Pattern FOR_EVENT = Pattern.compile("(\\w+)\\.class\\s*,.*?(\\w+)\\s*->\\s*$", Pattern.DOTALL);
	/** What isn't in the usual imports. */
	private static final List<String> MORE_JAVA = List.of("java.io", "java.math", "java.net", "java.net.http", "java.nio.charset", "java.nio.file",
			"java.sql", "java.text", "java.time.format", "java.time.temporal", "java.util.concurrent.atomic", "java.util.regex", "java.util.zip");
	private static final int MOST_NAMES = 3;

	private final Elements elements;
	private final Types types;
	/** Finds all classes with a name, also the ones that need an import. */
	private final Function<String, Collection<String>> classes;

	/** @param classes gives the full names of the classes in jars that have this short name */
	NameHints(Elements elements, Types types, Function<String, Collection<String>> classes) {
		this.elements = elements;
		this.types = types;
		this.classes = classes;
	}

	/**
	 * @param message all lines of "cannot find symbol"
	 * @param code the file
	 * @param at where the name is, or the dot in front of it
	 * @return whole sentences, or "" when there's nothing to add
	 */
	String of(String message, BareCode code, int at) {
		Matcher symbol = SYMBOL.matcher(message);
		if (!symbol.find()) return "";
		String kind = symbol.group(1);
		String name = symbol.group(2);
		Matcher location = LOCATION.matcher(message);
		String where = location.find() ? CompilerMessage.withoutDetails(location.group(1)) : "";
		if (where.endsWith("]")) return name.equals("length") || name.equals("size") ? "For an array it's .length, without brackets." : "";
		PackageElement folder = location.hasMatch() && location.group().contains("package ") ? elements.getPackageElement(where) : null;
		if (folder != null) return didYouMean(name, namesIn(folder.getEnclosedElements(), _ -> true));

		TypeElement type = where.isEmpty() ? null : elements.getTypeElement(where);
		// In a script, everything of Script is there too.
		boolean isInFile = type == null || code.charAt(at) != '.';
		List<Element> members = Stream.concat(type == null ? Stream.of() : elements.getAllMembers(type).stream(),
				isInFile ? elements.getAllMembers(elements.getTypeElement(Script.class.getName())).stream() : Stream.of()).collect(Collectors.toList());
		if (kind.equals("method")) return method(name, type, members, isInFile, code, at);
		if (kind.equals("variable")) {
			String variable = variable(name, type, members, isInFile, code, at);
			if (!isInFile || !variable.isEmpty()) return variable;
		}
		return Character.isUpperCase(name.charAt(0)) ? className(name, code) : "";
	}

	private String method(String name, TypeElement type, List<Element> members, boolean isInFile, BareCode code, int at) {
		Set<String> methods = namesIn(members, member -> member.getKind() == ElementKind.METHOD);
		if (name.equals("length") && methods.contains("size")) return "Here it's size().";
		if (name.equals("size") && methods.contains("length")) return "Here it's length().";
		String onlyFor = isInFile ? "" : onlyFor(name, type, code, at);
		if (!onlyFor.isEmpty()) return onlyFor;
		if (namesIn(members, member -> member.getKind().isField()).contains(name)) return "It has no brackets: " + name;
		return didYouMean(name, methods);
	}

	/** Bukkit has a type for everything that can use commands, and one for all entities. Most methods are only in the one for players. */
	private String onlyFor(String name, TypeElement type, BareCode code, int at) {
		for (String better : List.of("LivingEntity", "Player")) {
			TypeElement other = elements.getTypeElement("org.bukkit.entity." + better);
			if (other == null || other.equals(type) || !types.isSubtype(types.erasure(other.asType()), types.erasure(type.asType()))) continue;
			if (!namesIn(elements.getAllMembers(other), member -> member.getKind() == ElementKind.METHOD).contains(name)) continue;
			return TypeHints.notEvery(type.getSimpleName().toString(), better, code.expressionBefore(at));
		}
		return "";
	}

	private String variable(String name, TypeElement type, List<Element> members, boolean isInFile, BareCode code, int at) {
		Set<String> fields = namesIn(members, member -> member.getKind().isField());
		if (type != null) {
			String newName = OldNames.NEW.get(type.getSimpleName() + "." + name);
			if (newName != null && fields.contains(newName)) return "It's called " + newName + " now.";
		}
		boolean isMethod = members.stream().anyMatch(member -> member.getSimpleName().contentEquals(name)
				&& member instanceof ExecutableElement method && method.getParameters().isEmpty());
		if (isMethod) return "It's a method, so it needs brackets: " + name + "()";
		if (name.equals("length") && namesIn(members, member -> member.getKind() == ElementKind.METHOD).contains("size")) return "Here it's size().";
		if (!isInFile) {
			String near = didYouMean(name, fields);
			return near.isEmpty() ? containing(name, fields) : near;
		}
		String here = calledHere(name, code, at);
		if (!here.isEmpty()) return here;
		for (Matcher own = OWN_NAME.matcher(code.code()); own.find();) {
			for (int i = 1; i <= own.groupCount(); i++) if (own.group(i) != null) fields.add(own.group(i));
		}
		fields.remove(name);
		return didYouMean(name, fields);
	}

	/** Skript has "player" everywhere, and here it only has the name that the code gave it. */
	private String calledHere(String name, BareCode code, int at) {
		if (!name.equals("player") && !name.equals("sender") && !name.equals("event")) return "";
		for (int open = code.openAround(at); open >= 0; open = code.openAround(open)) {
			if (code.charAt(open) != '(') continue;
			String method = code.nameBefore(open);
			String start = code.lambdaStart(open, at);
			if (start == null) continue;
			if (method.equals("command") && name.equals("player")) {
				return "In a command it's the sender. With playerCommand(..., (player, args) -> ...) it's always a player.";
			}
			if (method.equals("playerCommand") && name.equals("sender")) return "In a playerCommand it's called player.";
			Matcher event = FOR_EVENT.matcher(start);
			if (!method.equals("on") || !event.find()) continue;
			String variable = event.group(2);
			if (name.equals("event")) return "Here it's called " + variable + ".";
			TypeElement type = findClass(event.group(1), code);
			if (!name.equals("player") || type == null) return "";
			Set<String> methods = namesIn(elements.getAllMembers(type), member -> member.getKind() == ElementKind.METHOD);
			if (methods.contains("getPlayer")) return "Write this above it: Player player = " + variable + ".getPlayer();";
			if (methods.contains("getEntity")) return "Write this around it: if (" + variable + ".getEntity() instanceof Player player) { ... }";
			return "";
		}
		return "";
	}

	private String className(String name, BareCode code) {
		Set<String> known = usualClasses();
		OWN_TYPE.matcher(code.code()).results().forEach(own -> known.add(own.group(1)));
		known.remove(name);
		List<String> withImport = Stream.concat(MORE_JAVA.stream().map(folder -> folder + "." + name).filter(full -> elements.getTypeElement(full) != null),
				classes.apply(name).stream()).distinct().sorted(Comparator.comparing(String::length)).toList();
		if (!withImport.isEmpty()) {
			return "It needs a line at the top of the file: " + withImport.stream().limit(MOST_NAMES).map(full -> "import " + full + ";").collect(Collectors.joining(" or "));
		}
		return didYouMean(name, known);
	}

	/** What scripts know without an import. */
	private Set<String> usualClasses() {
		Set<String> names = new HashSet<>();
		for (String folder : Stream.concat(Stream.of("java.lang"), ScriptSource.WILDCARD_IMPORTS.stream()).toList()) {
			PackageElement element = elements.getPackageElement(folder);
			if (element != null) names.addAll(namesIn(element.getEnclosedElements(), _ -> true));
		}
		for (String full : ScriptSource.SINGLE_IMPORTS) names.add(full.substring(full.lastIndexOf('.') + 1));
		return names;
	}

	/** Null when the file doesn't know a class with this name. */
	private TypeElement findClass(String name, BareCode code) {
		Matcher imported = Pattern.compile("import\\s+([\\w.]+\\." + name + ")\\s*;").matcher(code.code());
		if (imported.find()) return elements.getTypeElement(imported.group(1));
		return Stream.concat(ScriptSource.WILDCARD_IMPORTS.stream().map(folder -> folder + "." + name),
				ScriptSource.SINGLE_IMPORTS.stream().filter(full -> full.endsWith("." + name)))
				.map(elements::getTypeElement).filter(type -> type != null).findFirst().orElse(null);
	}

	private static Set<String> namesIn(Collection<? extends Element> elements, Predicate<Element> filter) {
		return elements.stream().filter(filter).map(element -> element.getSimpleName().toString()).collect(Collectors.toCollection(HashSet::new));
	}

	private static String didYouMean(String name, Set<String> names) {
		int most = name.length() < 3 ? 0 : name.length() < 6 ? 1 : name.length() < 12 ? 2 : 3;
		Map<Integer, Set<String>> byDistance = names.stream().filter(other -> other.length() > 1)
				.collect(Collectors.groupingBy(other -> distance(name, other), Collectors.toCollection(TreeSet::new)));
		for (int i = 0; i <= most; i++) if (byDistance.containsKey(i)) return question(byDistance.get(i).stream().toList());
		return "";
	}

	/** Sound.LEVEL_UP is a part of ENTITY_PLAYER_LEVELUP. */
	private static String containing(String name, Set<String> names) {
		String part = name.replace("_", "").toUpperCase(Locale.ROOT);
		if (part.length() < 4) return "";
		return question(names.stream().filter(other -> other.replace("_", "").contains(part))
				.sorted(Comparator.comparing(String::length).thenComparing(Comparator.naturalOrder())).toList());
	}

	private static String question(List<String> names) {
		if (names.isEmpty()) return "";
		List<String> some = names.subList(0, Math.min(names.size(), MOST_NAMES));
		return "Did you mean " + (some.size() == 1 ? some.getFirst()
				: String.join(", ", some.subList(0, some.size() - 1)) + " or " + some.getLast()) + "?";
	}

	/**
	 * How many letters are wrong, missing, too many or swapped with the next one. Capital letters don't count. A wrong letter
	 * makes another word out of a short one, so there it counts twice.
	 */
	static int distance(String typed, String name) {
		String a = typed.toLowerCase(Locale.ROOT);
		String b = name.toLowerCase(Locale.ROOT);
		int[][] steps = new int[a.length() + 1][b.length() + 1];
		for (int i = 0; i <= a.length(); i++) steps[i][0] = i;
		for (int j = 0; j <= b.length(); j++) steps[0][j] = j;
		for (int i = 1; i <= a.length(); i++) {
			for (int j = 1; j <= b.length(); j++) {
				int change = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : a.length() < 5 ? 2 : 1;
				steps[i][j] = Math.min(Math.min(steps[i - 1][j] + 1, steps[i][j - 1] + 1), steps[i - 1][j - 1] + change);
				boolean isSwapped = i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1);
				if (isSwapped) steps[i][j] = Math.min(steps[i][j], steps[i - 2][j - 2] + 1);
			}
		}
		return steps[a.length()][b.length()];
	}
}
