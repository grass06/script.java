package dev.scriptjava.internal;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import dev.scriptjava.internal.CodeTips.Tip;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/** About texts that players see in another way than it looks like in the code. */
final class TextTips {
	private static final String COMPONENT = "net.kyori.adventure.text.ComponentLike";
	/** Where the methods are that show texts as they are. */
	private static final List<String> GAME = List.of("org.bukkit.", "io.papermc.paper.", "com.destroystokyo.paper.", "net.kyori.adventure.");
	/** The ones of script.java with text that players see. */
	private static final Set<String> OURS = Set.of("send", "broadcast", "actionBar", "title", "toast", "book", "text", "item", "head", "menu", "button", "storage",
			"askForItems", "trades", "customAdvancement", "customBlock", "customEnchant", "customMob", "ask", "confirm", "form", "line", "longText", "checkbox", "choice", "slider", "hologram", "lines",
			"npc", "sidebar", "bossBar", "tabList", "nameTag", "game", "onlyFor", "smallCaps");
	/** The ones of script.java with code that gives such a text. */
	private static final Set<String> FROM_CODE = Set.of("chatFormat", "placeholder");
	private static final Map<Character, String> NAMES = Map.ofEntries(Map.entry('0', "black"), Map.entry('1', "dark_blue"), Map.entry('2', "dark_green"),
			Map.entry('3', "dark_aqua"), Map.entry('4', "dark_red"), Map.entry('5', "dark_purple"), Map.entry('6', "gold"), Map.entry('7', "gray"),
			Map.entry('8', "dark_gray"), Map.entry('9', "blue"), Map.entry('a', "green"), Map.entry('b', "aqua"), Map.entry('c', "red"),
			Map.entry('d', "light_purple"), Map.entry('e', "yellow"), Map.entry('f', "white"), Map.entry('k', "obfuscated"), Map.entry('l', "bold"),
			Map.entry('m', "strikethrough"), Map.entry('n', "underlined"), Map.entry('o', "italic"), Map.entry('r', "reset"));
	private static final Pattern TAG = Pattern.compile("<(?:" + String.join("|", NAMES.values())
			+ "|b|i|em|u|st|obf|grey|dark_grey|rainbow|newline|br|#[0-9a-fA-F]{6}|(?:gradient|rainbow|color|c|hover|click|font|key|lang):[^>]*)>");
	/** Not the & of an address like "?a=1&b=2". The ones with a &sect; work, because other plugins have those in their texts. */
	private static final Pattern CODE = Pattern.compile("(?<![\\w&])&([0-9a-fk-or])(?=\\S|$)");
	private static final Pattern CODES = Pattern.compile("(?<![\\w&])(?:[&\u00a7][0-9a-fk-or])+(?=\\S)");
	/** What someone sees from an object, and what they want to see. */
	private static final Map<String, List<String>> SHOWN = Map.of(
			"org.bukkit.OfflinePlayer", List.of("CraftPlayer{name=Steve}", "Put .getName() behind %s."),
			"org.bukkit.command.CommandSender", List.of("CraftPlayer{name=Steve}", "Put .getName() behind %s."),
			"org.bukkit.World", List.of("CraftWorld{name=world}", "Put .getName() behind %s."),
			"org.bukkit.inventory.ItemStack", List.of("ItemStack{STONE x 1}", "Put .getType() behind %s."),
			"org.bukkit.block.Block", List.of("CraftBlock{pos=...}", "Put .getType() behind %s."),
			"org.bukkit.Location", List.of("Location{world=...}", "There's .getBlockX() and the like."),
			COMPONENT, List.of("TextComponentImpl{content=...}", "Put plain(...) around %s."));
	private static final Pattern FOR_THE_CONSOLE = Pattern.compile("log|print(?:ln|f)?|info|warning|warn|severe|error|fine|debug|addSuppressed");

	private final AnalyzedCode code;

	TextTips(AnalyzedCode code) {
		this.code = code;
	}

	/** player.sendMessage("&lt;green>Hi"), or send(player, "&aHi") */
	Tip colors(MethodInvocationTree call) {
		ExecutableElement method = code.methodOf(call);
		if (method == null) return null;
		boolean isOurs = code.isOurs(method);
		String owner = AnalyzedCode.ownerOf(method);
		boolean isFromCode = isOurs && FROM_CODE.contains(method.getSimpleName().toString());
		if (!isFromCode && (isOurs ? !OURS.contains(method.getSimpleName().toString()) : GAME.stream().noneMatch(owner::startsWith))) return null;
		for (int i = 0; i < call.getArguments().size(); i++) {
			TypeMirror type = code.parameterOf(method, i);
			if (isFromCode ? !(call.getArguments().get(i) instanceof LambdaExpressionTree) : !code.isText(type) && !code.isA(type, "java.util.Collection")) continue;
			for (LiteralTree text : code.textsIn(call.getArguments().get(i))) {
				Tip tip = color(text, method, call, i, isOurs);
				if (tip != null) return tip;
			}
		}
		return null;
	}

	private Tip color(LiteralTree text, ExecutableElement method, MethodInvocationTree call, int number, boolean isOurs) {
		Matcher old = CODE.matcher((String) text.getValue());
		boolean hasCode = old.find();
		String problem = hasCode ? "Codes like " + old.group() + " don't work here. " : "";
		if (isOurs) return hasCode ? new Tip(code.startOf(text), problem + "Write <" + NAMES.get(old.group(1).charAt(0)) + ">.") : null;
		Matcher tag = TAG.matcher((String) text.getValue());
		if (tag.find()) problem = tag.group() + " only works in methods of script.java. ";
		else if (!hasCode) return null;
		String instead = instead(method, call, number);
		return instead == null ? null : new Tip(code.startOf(text), problem + "Use " + instead + ".");
	}

	/** What to write instead of a method of the server, or null. */
	private String instead(ExecutableElement method, MethodInvocationTree call, int number) {
		String name = method.getSimpleName().toString();
		ExpressionTree receiver = AnalyzedCode.receiverOf(call);
		String to = receiver == null ? "player" : code.shortTextOf(receiver, "player");
		String text = argument(call, number);
		return switch (name) {
			case "sendMessage", "sendRawMessage", "sendPlainMessage" -> "send(" + to + ", " + text + ")";
			case "broadcastMessage", "broadcast" -> "broadcast(" + text + ")";
			case "sendActionBar" -> "actionBar(" + to + ", " + text + ")";
			case "sendTitle" -> "title(" + to + ", " + argument(call, 0) + ", " + argument(call, 1) + ")";
			case "setPlayerListHeader" -> "tabList(" + to + ", " + text + ", \"...\")";
			case "setPlayerListFooter" -> "tabList(" + to + ", \"...\", " + text + ")";
			case "setPlayerListHeaderFooter" -> "tabList(" + to + ", " + argument(call, 0) + ", " + argument(call, 1) + ")";
			case "createInventory" -> "menu(" + text + ", rows)";
			case "createBossBar" -> "bossBar(player, " + text + ", 1)";
			case "text" -> "text(" + text + ")";
			default -> receiver == null ? null : withComponent(name, call, number, receiver);
		};
	}

	/** With tags instead of codes. */
	private String argument(MethodInvocationTree call, int number) {
		if (number >= call.getArguments().size()) return "\"...\"";
		return CODES.matcher(code.shortTextOf(call.getArguments().get(number), "\"...\"")).replaceAll(found -> found.group().chars()
				.filter(c -> c != '&' && c != '\u00a7').mapToObj(c -> "<" + NAMES.get((char) c) + ">").collect(Collectors.joining()));
	}

	/** Most old methods have a new one that takes a component. */
	private String withComponent(String name, MethodInvocationTree call, int number, ExpressionTree receiver) {
		String newName = name.equals("kickPlayer") ? "kick" : name.startsWith("set") && name.length() > 3
				? Character.toLowerCase(name.charAt(3)) + name.substring(4) : name;
		TypeMirror owner = code.typeOf(receiver);
		for (ExecutableElement other : owner == null ? List.<ExecutableElement>of() : code.methodsOf(owner)) {
			String otherName = other.getSimpleName().toString();
			if (!otherName.equals(name) && !otherName.equals(newName) || other.getParameters().size() != call.getArguments().size()) continue;
			TypeMirror type = other.getParameters().get(number).asType();
			boolean isList = code.isA(type, "java.util.List") && otherName.equals("lore");
			if (!isList && !code.isA(type, COMPONENT)) continue;
			List<String> arguments = new ArrayList<>();
			for (int i = 0; i < call.getArguments().size(); i++) {
				arguments.add(i != number ? argument(call, i) : isList ? "List.of(text(\"...\"))" : "text(" + argument(call, i) + ")");
			}
			return code.shortTextOf(receiver, "...") + "." + otherName + "(" + String.join(", ", arguments) + ")";
		}
		return null;
	}

	/** "Hi " + player */
	Tip object(BinaryTree sum, TreePath path) {
		if (sum.getKind() != Tree.Kind.PLUS || !code.isText(code.typeOf(sum)) || isForTheConsole(path)) return null;
		for (ExpressionTree part : List.of(sum.getLeftOperand(), sum.getRightOperand())) {
			String better = shown(part);
			if (better != null) return new Tip(code.startOf(part), better);
		}
		return null;
	}

	/** "%s".formatted(player) */
	Tip formatted(MethodInvocationTree call, TreePath path) {
		ExecutableElement method = code.methodOf(call);
		if (method == null || !method.getSimpleName().toString().matches("format(?:ted)?") || !AnalyzedCode.ownerOf(method).equals("java.lang.String")
				|| isForTheConsole(path)) return null;
		for (ExpressionTree argument : call.getArguments()) {
			String better = shown(argument);
			if (better != null) return new Tip(code.startOf(argument), better);
		}
		return null;
	}

	private String shown(ExpressionTree value) {
		TypeMirror type = code.typeOf(value);
		if (type != null && type.getKind() == TypeKind.ARRAY) return "This gives something like [I@1b28cdfa. Put Arrays.toString(...) around " + code.shortTextOf(value, "it") + ".";
		return SHOWN.entrySet().stream().filter(entry -> code.isA(type, entry.getKey())).map(Map.Entry::getValue)
				.map(texts -> "This gives something like " + texts.getFirst() + ". " + texts.getLast().formatted(code.shortTextOf(value, "it")))
				.findFirst().orElse(null);
	}

	/** Whether it only goes in the console, where it's good to see everything about an object. */
	private static boolean isForTheConsole(TreePath path) {
		for (TreePath at = path.getParentPath(); at != null; at = at.getParentPath()) {
			Tree user = at.getLeaf();
			if (user instanceof MethodInvocationTree call) {
				String select = call.getMethodSelect().toString();
				if (FOR_THE_CONSOLE.matcher(select.substring(select.lastIndexOf('.') + 1)).matches()) return true;
			}
			if (user instanceof NewClassTree made && made.getIdentifier().toString().matches(".*(?:Exception|Error)")) return true;
			if (user instanceof StatementTree || user instanceof LambdaExpressionTree) return false;
		}
		return false;
	}
}
