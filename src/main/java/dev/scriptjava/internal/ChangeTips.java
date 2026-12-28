package dev.scriptjava.internal;

import com.sun.source.tree.BlockTree;
import com.sun.source.tree.BreakTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.scriptjava.internal.CodeTips.Tip;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/** About changes that nobody sees, because they're made to a copy. */
final class ChangeTips {
	/**
	 * A method that gives a copy.
	 *
	 * @param owners the classes that have it
	 * @param back how the change gets there, with the object it's from and the changed copy
	 */
	private record Copy(List<String> owners, String back) {}

	private static final Map<String, Copy> COPIES = Map.of(
			"getLocation", new Copy(List.of("org.bukkit.entity.Entity"), "%s.teleport(%s);"),
			"getVelocity", new Copy(List.of("org.bukkit.entity.Entity"), "%s.setVelocity(%s);"),
			"getItemMeta", new Copy(List.of("org.bukkit.inventory.ItemStack"), "%s.setItemMeta(%s);"),
			"getBlockData", new Copy(List.of("org.bukkit.block.Block"), "%s.setBlockData(%s);"),
			"getState", new Copy(List.of("org.bukkit.block.Block"), "%2$s.update();"));
	/** What belongs to a copy, and changes along with it. */
	private static final Set<String> PARTS = Set.of("getSide", "getTargetSide", "getPersistentDataContainer");
	private static final Pattern SAFE_LIST = Pattern.compile("(?:Concurrent|CopyOnWrite)\\w*");

	private final AnalyzedCode code;

	ChangeTips(AnalyzedCode code) {
		this.code = code;
	}

	/** The object that a copy is from, like "player" for player.getLocation(). Null when the value isn't a new copy. */
	private MethodInvocationTree copyIn(ExpressionTree value) {
		if (!(AnalyzedCode.inside(value) instanceof MethodInvocationTree call) || !call.getArguments().isEmpty()) return null;
		ExecutableElement method = code.methodOf(call);
		ExpressionTree receiver = AnalyzedCode.receiverOf(call);
		Copy copy = method == null || receiver == null ? null : COPIES.get(method.getSimpleName().toString());
		return copy != null && copy.owners.stream().anyMatch(owner -> code.isA(code.typeOf(receiver), owner)) ? call : null;
	}

	/** Whether calling this changes the object itself, and doesn't only ask it something. */
	private boolean isChange(MethodInvocationTree call) {
		ExecutableElement method = code.methodOf(call);
		ExpressionTree receiver = AnalyzedCode.receiverOf(call);
		if (method == null || receiver == null || call.getArguments().isEmpty() && !method.getSimpleName().toString().matches("normalize|zero")) return false;
		TypeMirror result = code.typeOf(call);
		boolean givesItself = result != null && result.getKind() == TypeKind.DECLARED && code.nameOf(result).equals(code.nameOf(code.typeOf(receiver)));
		return result != null && result.getKind() == TypeKind.VOID || givesItself || method.getSimpleName().toString().matches("(?:set|add|remove)[A-Z].*");
	}

	/** player.getLocation().setYaw(90); */
	Tip lost(ExpressionStatementTree statement) {
		if (!(statement.getExpression() instanceof MethodInvocationTree call) || !isChange(call)) return null;
		ExpressionTree receiver = AnalyzedCode.receiverOf(call);
		MethodInvocationTree copy = copyIn(receiver);
		if (copy == null) return null;
		String name = code.methodOf(copy).getSimpleName().toString();
		String from = code.shortTextOf(AnalyzedCode.receiverOf(copy), "...");
		String text = code.textOf(call);
		String change = text.substring(Math.min(text.length(), code.endOf(receiver) - code.startOf(call)));
		boolean isShort = text.length() <= 60 && !text.contains("\n");
		String better = switch (name) {
			case "getItemMeta" -> "Use " + from + ".editMeta(meta -> meta" + (isShort ? change : ". ...") + ");";
			case "getState" -> "Put it in a variable, change that one, and use .update() on it.";
			default -> {
				boolean givesItself = code.typeOf(call).getKind() != TypeKind.VOID;
				yield givesItself && isShort ? "Use " + COPIES.get(name).back.formatted(from, text)
						: "Put it in a variable, change that one, and use " + COPIES.get(name).back.formatted(from, "...");
			}
		};
		return new Tip(code.startOf(call), "This changes a copy, and nothing else. " + better);
	}

	/**
	 * ItemMeta meta = item.getItemMeta(); meta.setUnbreakable(true); and nothing after it.
	 *
	 * @param value what the variable has from the start
	 * @param path where it's made
	 */
	Tip notGivenBack(Tree variable, ExpressionTree value, TreePath path) {
		MethodInvocationTree copy = value == null ? null : copyIn(value);
		Tree around = copy == null ? null : code.codeAround(path);
		if (around == null) return null;
		Uses uses = new Uses(code.elementOf(variable), code.isA(code.typeOf(copy), "org.bukkit.inventory.meta.ItemMeta") || code.isA(code.typeOf(copy), "org.bukkit.block.BlockState"));
		uses.scan(new TreePath(path.getParentPath(), around), null);
		if (uses.isElsewhere || uses.change == null) return null;
		String from = code.shortTextOf(AnalyzedCode.receiverOf(copy), "...");
		String back = COPIES.get(code.methodOf(copy).getSimpleName().toString()).back.formatted(from, code.elementOf(variable).getSimpleName());
		return new Tip(code.startOf(uses.change), "This changes a copy, and nothing else. Write " + back + " after it.");
	}

	/** What happens to a variable that has a copy. */
	private final class Uses extends TreePathScanner<Void, Void> {
		private final Element variable;
		/** Whether it doesn't matter when something only reads it. */
		private final boolean mayBeRead;
		private MethodInvocationTree change;
		private boolean isElsewhere;

		Uses(Element variable, boolean mayBeRead) {
			this.variable = variable;
			this.mayBeRead = mayBeRead;
		}

		@Override
		public Void visitIdentifier(IdentifierTree name, Void nothing) {
			if (!code.isVariable(name, variable)) return null;
			TreePath select = getCurrentPath().getParentPath();
			if (!(select.getLeaf() instanceof MemberSelectTree) || !(select.getParentPath().getLeaf() instanceof MethodInvocationTree call)) {
				isElsewhere = true;
				return null;
			}
			TreePath path = select.getParentPath();
			// sign.getSide(Side.FRONT).line(0, ...)
			if (PARTS.contains(code.methodOf(call).getSimpleName().toString()) && path.getParentPath().getLeaf() instanceof MemberSelectTree
					&& path.getParentPath().getParentPath().getLeaf() instanceof MethodInvocationTree next) {
				path = path.getParentPath().getParentPath();
				call = next;
			}
			Tree user = path.getParentPath().getLeaf();
			boolean isAlone = user instanceof ExpressionStatementTree || user instanceof LambdaExpressionTree;
			String method = code.methodOf(call).getSimpleName().toString();
			if (isAlone && isChange(call) && !method.equals("update")) {
				if (change == null) change = call;
			} else if (!mayBeRead || method.equals("update") || method.equals("copy")) {
				isElsewhere = true;
			}
			return null;
		}
	}

	/** for (String name : names) names.remove(name); */
	Tip whileLooping(EnhancedForLoopTree loop, TreePath path) {
		ExpressionTree things = AnalyzedCode.inside(loop.getExpression());
		boolean isPart = things instanceof MethodInvocationTree call && call.getArguments().isEmpty() && AnalyzedCode.receiverOf(call) != null
				&& code.isA(code.typeOf(AnalyzedCode.receiverOf(call)), "java.util.Map");
		ExpressionTree list = isPart ? AnalyzedCode.receiverOf((MethodInvocationTree) things) : things;
		if (!(list instanceof IdentifierTree) && !(list instanceof MemberSelectTree)) return null;
		TypeMirror type = code.typeOf(list);
		if (!code.isA(type, "java.util.Collection") && !code.isA(type, "java.util.Map") || SAFE_LIST.matcher(code.nameOf(type)).matches() || isSafe(list, path)) return null;

		String name = code.textOf(list);
		MethodInvocationTree[] found = new MethodInvocationTree[1];
		new TreePathScanner<Void, Void>() {
			@Override
			public Void visitMethodInvocation(MethodInvocationTree call, Void nothing) {
				ExpressionTree receiver = AnalyzedCode.receiverOf(call);
				ExecutableElement method = code.methodOf(call);
				boolean isSame = receiver != null && (code.textOf(receiver).equals(name) || code.textOf(receiver).equals(code.textOf(things)));
				if (found[0] == null && isSame && method != null && method.getSimpleName().toString().matches("add|addAll|remove|removeAll|removeIf|clear")
						&& !isLast(getCurrentPath())) found[0] = call;
				return super.visitMethodInvocation(call, nothing);
			}

			@Override
			public Void visitLambdaExpression(LambdaExpressionTree lambda, Void nothing) {
				// Mostly that runs later.
				return null;
			}
		}.scan(new TreePath(path, loop.getStatement()), null);
		return found[0] == null ? null : new Tip(code.startOf(found[0]),
				"This fails, because the loop still goes through " + name + ". Let it go through List.copyOf(" + code.shortTextOf(things, "...") + ").");
	}

	/** Whether it's made as a list that can change at any time. */
	private boolean isSafe(ExpressionTree list, TreePath path) {
		Element element = code.elementOf(list);
		if (element == null) return true;
		Pattern made = Pattern.compile("\\b" + Pattern.quote(element.getSimpleName().toString()) + "\\s*=\\s*new\\s+(?:[\\w.]+\\.)?" + SAFE_LIST.pattern());
		return made.matcher(code.textOf(path.getCompilationUnit())).find();
	}

	/** Whether the loop ends right after it. */
	private static boolean isLast(TreePath path) {
		TreePath at = path;
		while (at != null && !(at.getLeaf() instanceof StatementTree)) at = at.getParentPath();
		if (at == null) return false;
		if (at.getLeaf() instanceof ReturnTree) return true;
		if (!(at.getParentPath().getLeaf() instanceof BlockTree block)) return false;
		StatementTree last = block.getStatements().getLast();
		return last instanceof BreakTree || last instanceof ReturnTree;
	}
}
