package dev.scriptjava.internal;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.yaml.snakeyaml.DumperOptions.FlowStyle;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.CollectionNode;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;

/**
 * The text of a YAML file that people change by hand. Something new goes in between, and all the rest stays the way they
 * wrote it. A name with dots, like "messages.start", is a part inside a part.
 */
public final class SettingsText {
	private static final Pattern COMMENT = Pattern.compile("[ \\t]+#.*");

	private String text;
	/** Null when there's nothing in it. */
	private MappingNode root;

	/** @throws YAMLException when it isn't a list of names and values */
	public SettingsText(String text) {
		parse(text);
	}

	private void parse(String text) {
		Node node = PlainData.yaml().compose(new StringReader(text));
		if (node != null && !(node instanceof MappingNode)) throw new YAMLException("it has no names and values");
		this.root = (MappingNode) node;
		this.text = text;
	}

	public boolean has(String name) {
		return find(name) != null;
	}

	/**
	 * What's behind this name: text, a list or a map with more of them, or one of Bukkit's types. Also numbers are text,
	 * because YAML thinks that 20:00 is one. Null when there's nothing.
	 */
	public Object get(String name) {
		Node node = find(name);
		return node == null ? null : value(node);
	}

	private static Object value(Node node) {
		return switch (node) {
			case ScalarNode text -> text.getTag().equals(Tag.NULL) ? null : text.getValue();
			case SequenceNode list -> {
				List<Object> items = new ArrayList<>();
				for (Node item : list.getValue()) items.add(value(item));
				yield items;
			}
			case MappingNode map when item(map, ConfigurationSerialization.SERIALIZED_TYPE_KEY) != null ->
					PlainData.toValue(new WithNumbers().read(map));
			case MappingNode map -> {
				Map<Object, Object> items = new LinkedHashMap<>();
				for (NodeTuple item : map.getValue()) items.put(value(item.getKeyNode()), value(item.getValueNode()));
				yield items;
			}
			default -> throw new YAMLException("Unknown: " + node);
		};
	}

	/** Bukkit's types want real numbers. */
	private static final class WithNumbers extends SafeConstructor {
		WithNumbers() {
			super(new LoaderOptions());
		}

		Object read(Node node) {
			return constructDocument(node);
		}
	}

	private Node find(String name) {
		Node node = root;
		for (String part : name.split("\\.")) {
			NodeTuple item = node instanceof MappingNode map ? item(map, part) : null;
			node = item == null ? null : item.getValueNode();
		}
		return node;
	}

	/** When a name is there twice, the last one counts. */
	private static NodeTuple item(MappingNode map, String name) {
		for (NodeTuple item : map.getValue().reversed()) {
			if (item.getKeyNode() instanceof ScalarNode key && key.getValue().equals(name)) return item;
		}
		return null;
	}

	/**
	 * Changes what's behind a name. Comments stay, except the ones inside of a value that needs other lines now.
	 *
	 * @param value what {@link PlainData#of} gives
	 * @param comment lines to write above it when it isn't there yet
	 * @return false when that isn't possible because of how someone wrote it
	 */
	public boolean set(String name, Object value, String... comment) {
		int dot = name.lastIndexOf('.');
		Node around = dot < 0 ? root : find(name.substring(0, dot));
		NodeTuple item = around instanceof MappingNode map ? item(map, name.substring(dot + 1)) : null;
		if (item == null) return add(name, value, comment);
		Node key = item.getKeyNode();
		Node old = item.getValueNode();
		int start = place(old.getStartMark());
		int end = place(old.getEndMark());
		// Behind "b: *a" it's the place of the other one.
		if (start < place(key.getEndMark())) return false;

		boolean inBrackets = ((MappingNode) around).getFlowStyle() == FlowStyle.FLOW;
		boolean oldInBrackets = old instanceof CollectionNode<?> items && !hasLines(items);
		if (inBrackets || oldInBrackets || isOneLine(old)) {
			// An empty list becomes one with lines, like all the others.
			boolean brackets = inBrackets || oldInBrackets && !((CollectionNode<?>) old).getValue().isEmpty();
			String now = onOneLine(value, brackets ? FlowStyle.FLOW : FlowStyle.BLOCK);
			// Without a value, that's right behind the name.
			if (now != null) return replace(start, end, text.charAt(start - 1) == ':' ? " " + now : now, name, value);
		}
		if (inBrackets) return false;

		// Only the lines of a list, or everything from the line with its name.
		boolean isList = old instanceof SequenceNode list && hasLines(list) && value instanceof Collection<?> items && !items.isEmpty();
		Mark first = (isList ? old : key).getStartMark();
		int from = startOfLine(text, first.getLine());
		String indent = text.substring(from, place(first));
		if (!indent.isBlank()) return false;
		int after = lineAfter(old);
		while (text.substring(startOfLine(text, after - 1), startOfLine(text, after)).isBlank()) after--;
		List<String> lines = new ArrayList<>(lines(name.substring(dot + 1), value, indent));
		if (isList) lines.removeFirst();
		else lines.set(0, lines.getFirst() + commentBehind(key, old));
		return replace(from, startOfLine(text, after), withLineEnds(lines), name, value);
	}

	private static List<String> lines(String name, Object value, String indent) {
		return PlainData.toYaml(Map.of(name, value)).lines().map(line -> line.isEmpty() ? line : indent + line).toList();
	}

	/** Where that is in the text. YAML counts an emoji as one letter. */
	private int place(Mark mark) {
		return text.offsetByCodePoints(0, mark.getIndex());
	}

	private static boolean isOneLine(Node node) {
		return node instanceof ScalarNode && node.getStartMark().getLine() == node.getEndMark().getLine();
	}

	/** How YAML writes it, or null when it takes more than one line. */
	private static String onOneLine(Object value, FlowStyle style) {
		String written = PlainData.yaml().dumpAs(Map.of("x", value), null, style).stripTrailing();
		if (written.contains("\n")) return null;
		return style == FlowStyle.FLOW ? written.substring("{x: ".length(), written.length() - 1) : written.substring("x: ".length());
	}

	/** What someone wrote in the same line as the name. */
	private String commentBehind(Node key, Node value) {
		boolean startsBelow = value.getStartMark().getLine() > key.getEndMark().getLine();
		if (!startsBelow && !isOneLine(value) && !(value instanceof CollectionNode<?>)) return "";
		int from = place(startsBelow ? key.getEndMark() : value.getEndMark());
		int lineEnd = text.indexOf('\n', from);
		Matcher comment = COMMENT.matcher(text.substring(from, lineEnd < 0 ? text.length() : lineEnd).stripTrailing());
		return comment.find() ? comment.group() : "";
	}

	private boolean replace(int from, int to, String with, String name, Object value) {
		return change(text.substring(0, from) + with + text.substring(to), () -> Objects.equals(get(name), asText(value)));
	}

	/** The way {@link #get} gives it. */
	private static Object asText(Object plain) {
		return switch (plain) {
			case null -> null;
			case Collection<?> items -> items.stream().map(SettingsText::asText).toList();
			case Map<?, ?> items -> {
				Map<Object, Object> all = new LinkedHashMap<>();
				items.forEach((key, item) -> all.put(asText(key), asText(item)));
				yield all;
			}
			default -> plain.toString();
		};
	}

	/** Takes over another text. When it can't be read, or when that isn't right, the old one stays. */
	private boolean change(String newText, BooleanSupplier isRight) {
		String old = text;
		try {
			parse(newText);
			if (isRight.getAsBoolean()) return true;
		} catch (YAMLException ignored) {
			// Someone wrote it in a way that this doesn't understand.
		}
		parse(old);
		return false;
	}

	private String lineEnd() {
		return text.contains("\r\n") ? "\r\n" : "\n";
	}

	private String withLineEnds(List<String> lines) {
		String lineEnd = lineEnd();
		return lines.stream().map(line -> line + lineEnd).collect(Collectors.joining());
	}

	/**
	 * Adds something below what's already in that part.
	 *
	 * @param value what {@link PlainData#of} gives
	 * @param comment lines to write above it
	 * @return false when there's no room for it, because someone wrote the part around it on one line
	 */
	public boolean add(String name, Object value, String... comment) {
		String[] parts = name.split("\\.");
		MappingNode around = root;
		int depth = 0;
		while (around != null && depth < parts.length - 1) {
			NodeTuple next = item(around, parts[depth]);
			if (next == null) break;
			if (!(next.getValueNode() instanceof MappingNode map)) return false;
			around = map;
			depth++;
		}
		if (around != null && !hasLines(around)) return false;

		String before = text.isEmpty() || text.endsWith("\n") ? text : text + lineEnd();
		int place = depth == 0 ? before.length() : startOfLine(before, lineAfter(around));
		String indent = " ".repeat(around == null ? 0 : around.getValue().getFirst().getKeyNode().getStartMark().getColumn());
		List<String> lines = new ArrayList<>();
		if (depth == 0 && !before.isBlank()) lines.add("");
		for (; depth < parts.length - 1; depth++) {
			lines.add(indent + parts[depth] + ":");
			indent += "  ";
		}
		String deepest = indent;
		Stream.of(comment).flatMap(String::lines).forEach(line -> lines.add(deepest + "# " + line));
		lines.addAll(lines(parts[depth], value, deepest));
		return change(before.substring(0, place) + withLineEnds(lines) + before.substring(place), () -> has(name));
	}

	private static boolean hasLines(CollectionNode<?> node) {
		return node.getFlowStyle() != FlowStyle.FLOW && !node.getValue().isEmpty();
	}

	/** The number of the line below everything in it. */
	private static int lineAfter(Node node) {
		return switch (node) {
			case MappingNode map when hasLines(map) -> lineAfter(map.getValue().getLast().getValueNode());
			case SequenceNode list when hasLines(list) -> lineAfter(list.getValue().getLast());
			default -> {
				Mark end = node.getEndMark();
				// A text below a | ends where the next line starts.
				boolean endsBelow = end.getColumn() == 0 && end.getLine() > node.getStartMark().getLine();
				yield endsBelow ? end.getLine() : end.getLine() + 1;
			}
		};
	}

	private static int startOfLine(String text, int line) {
		int place = 0;
		for (int i = 0; i < line; i++) {
			int end = text.indexOf('\n', place);
			if (end < 0) return text.length();
			place = end + 1;
		}
		return place;
	}

	@Override
	public String toString() {
		return text;
	}
}
