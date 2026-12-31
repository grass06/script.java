package dev.scriptjava.internal;

import dev.scriptjava.Script;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The methods that scripts use, also the ones of what they get from those, like a menu. Hints show how to write them. */
final class ScriptMethods {
	/** How code starts, by what the method calls it. */
	static final Map<String, String> CODE = Map.ofEntries(
			Map.entry("ArgsCallback", "(sender, args) ->"),
			Map.entry("ChatCallback", "(player, message) ->"),
			Map.entry("CommandCallback", "(sender, args) ->"),
			Map.entry("DiscordCommandCallback", "(use, args) ->"),
			Map.entry("EventCallback", "event ->"),
			Map.entry("MenuClickCallback", "(player, click) ->"),
			Map.entry("PlaceholderCallback", "() ->"),
			Map.entry("PlayerArgsCallback", "(player, args) ->"),
			Map.entry("PlayerCallback", "player ->"),
			Map.entry("PlayerCommandCallback", "(player, args) ->"),
			Map.entry("PlayerPlaceholderCallback", "player ->"),
			Map.entry("PlayerThingCallback", "(player, thing) ->"),
			Map.entry("PlayerThreeThingsCallback", "(player, a, b, c) ->"),
			Map.entry("PlayerTwoThingsCallback", "(player, a, b) ->"),
			Map.entry("RepeatCallback", "i ->"),
			Map.entry("RepeatTimerCallback", "(i, timer) ->"),
			Map.entry("TabCallback", "(sender, args) ->"),
			Map.entry("TaskCallback", "() ->"),
			Map.entry("TextCallback", "text ->"),
			Map.entry("ThingCallback", "thing ->"),
			Map.entry("TimerCallback", "timer ->"),
			Map.entry("TwoThingsCallback", "(a, b) ->"),
			Map.entry("WebsiteCallback", "visit ->"));

	/** The ones that scripts can use everywhere, and whose last argument is code. The shortest are first. */
	private static final Map<String, List<Method>> WITH_CODE = withCode(Set.of(Script.class));
	/** The same for what scripts get from those. */
	private static final Map<String, List<Method>> AFTER_A_DOT = withCode(types());
	private static final Set<String> OF_SCRIPT = Arrays.stream(Script.class.getMethods())
			.filter(method -> method.getDeclaringClass() == Script.class).map(Method::getName).collect(Collectors.toUnmodifiableSet());

	/** Like "event" or "(player, args)". */
	private static final Pattern NAMES = Pattern.compile("[a-z]\\w*|\\([\\w, ]*\\)");

	private ScriptMethods() {}

	private static Map<String, List<Method>> withCode(Set<Class<?>> types) {
		return types.stream().flatMap(type -> Arrays.stream(type.getMethods()))
				.filter(method -> method.getParameterCount() > 0 && CODE.containsKey(lastParameter(method).getSimpleName()))
				.sorted(Comparator.comparingInt(Method::getParameterCount).thenComparing(method -> CODE.get(lastParameter(method).getSimpleName()).length()))
				.collect(Collectors.groupingBy(Method::getName));
	}

	private static Class<?> lastParameter(Method method) {
		return method.getParameterTypes()[method.getParameterCount() - 1];
	}

	/** What the methods of {@link Script} give back, and what the methods of that do. */
	private static Set<Class<?>> types() {
		Set<Class<?>> found = new HashSet<>();
		Queue<Class<?>> next = new ArrayDeque<>(Set.of(Script.class));
		while (!next.isEmpty()) {
			for (Method method : next.remove().getMethods()) {
				Class<?> type = method.getReturnType();
				if (type.getPackage() == Script.class.getPackage() && found.add(type)) next.add(type);
			}
		}
		return found;
	}

	/** Whether scripts can use one with this name everywhere. */
	static boolean isOfScript(String name) {
		return OF_SCRIPT.contains(name);
	}

	/**
	 * How to use one with its code, like {@code on(PlayerJoinEvent.class, event -> { ... });}.
	 *
	 * @param isAfterDot whether it's a method of something else, like of a menu
	 * @param arguments the other ones, as someone wrote them
	 * @return null when no method with this name takes code
	 */
	static String withCode(String name, boolean isAfterDot, List<String> arguments) {
		List<Method> methods = (isAfterDot ? AFTER_A_DOT : WITH_CODE).get(name);
		if (methods == null) return null;
		// Who writes "event" at the end, or "(player, args)", means what the code gets.
		boolean hasNames = arguments.size() >= methods.getFirst().getParameterCount() && NAMES.matcher(arguments.getLast()).matches();
		int given = arguments.size() - (hasNames ? 1 : 0);
		Method method = methods.stream().filter(each -> each.getParameterCount() - 1 == given).findFirst().orElse(methods.getFirst());
		int count = method.getParameterCount() - 1;
		String others = given < count ? "..." : arguments.stream().limit(count).collect(Collectors.joining(", "));
		if (name.equals("on") && others.matches("[\\w.]*\\p{Upper}\\w*")) others += ".class";
		if (others.contains("\n") || others.length() > 60) others = "...";
		return name + "(" + others + (others.isEmpty() ? "" : ", ") + CODE.get(lastParameter(method).getSimpleName()) + " { ... });";
	}
}
