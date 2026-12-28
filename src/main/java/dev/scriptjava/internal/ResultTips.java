package dev.scriptjava.internal;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.EmptyStatementTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.SwitchTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import dev.scriptjava.internal.CodeTips.Tip;
import java.util.List;
import java.util.Set;
import javax.lang.model.element.ExecutableElement;

/** About numbers that get lost, results that nothing uses, and code that runs when it shouldn't. */
final class ResultTips {
	private static final Set<Tree.Kind> CALCULATIONS = Set.of(Tree.Kind.PLUS, Tree.Kind.MINUS, Tree.Kind.MULTIPLY, Tree.Kind.DIVIDE);
	private static final Set<Tree.Kind> COMPARISONS = Set.of(Tree.Kind.LESS_THAN, Tree.Kind.GREATER_THAN, Tree.Kind.LESS_THAN_EQUAL, Tree.Kind.GREATER_THAN_EQUAL,
			Tree.Kind.EQUAL_TO, Tree.Kind.NOT_EQUAL_TO);

	private final AnalyzedCode code;

	ResultTips(AnalyzedCode code) {
		this.code = code;
	}

	/** name.replace("a", "b"); */
	Tip unused(ExpressionStatementTree statement) {
		if (!(statement.getExpression() instanceof MethodInvocationTree call)) return null;
		ExecutableElement method = code.methodOf(call);
		ExpressionTree receiver = AnalyzedCode.receiverOf(call);
		if (method == null || receiver == null) return null;
		String component = "net.kyori.adventure.text.Component";
		boolean isText = AnalyzedCode.ownerOf(method).equals("java.lang.String") && code.isText(code.typeOf(call));
		if (!isText && !(code.isA(code.typeOf(receiver), component) && code.isA(code.typeOf(call), component))) return null;
		boolean isName = receiver instanceof IdentifierTree || receiver instanceof MemberSelectTree;
		String name = code.shortTextOf(receiver, "...");
		return new Tip(code.startOf(call), "This gives a new text, and the old one stays the same. " + (isName
				? "Write " + name + " = " + name + "." + method.getSimpleName() + "(...);" : "Nothing uses the new one."));
	}

	/** double part = kills / deaths; */
	Tip division(BinaryTree division, TreePath path) {
		if (division.getKind() != Tree.Kind.DIVIDE || !code.isWhole(code.typeOf(division))) return null;
		Long left = constant(division.getLeftOperand());
		Long right = constant(division.getRightOperand());
		if (left != null && right != null && right != 0 && left % right == 0) return null;
		String first = code.shortTextOf(division.getLeftOperand(), "...");
		String second = code.shortTextOf(division.getRightOperand(), "...");
		String better = isPercent(division, path) ? first + " * 100 / " + second
				: !losesFraction(division, path) ? null : right == null ? "(double) " + first + " / " + second : first + " / " + right + ".0";
		return better == null ? null : new Tip(code.startOf(division), "Both are whole numbers, so the result is one too: 1 / 2 is 0. Write " + better + ".");
	}

	/** kills / deaths * 100 */
	private static boolean isPercent(BinaryTree division, TreePath path) {
		return path.getParentPath().getLeaf() instanceof BinaryTree product && product.getKind() == Tree.Kind.MULTIPLY && product.getLeftOperand() == division
				&& Long.valueOf(100).equals(constant(product.getRightOperand()));
	}

	/** Whether what's behind the point matters where the result goes. */
	private boolean losesFraction(BinaryTree division, TreePath path) {
		Tree value = division;
		for (TreePath at = path.getParentPath(); at != null; at = at.getParentPath()) {
			Tree user = at.getLeaf();
			switch (user) {
				case ParenthesizedTree _, UnaryTree _ -> {}
				case ConditionalExpressionTree either -> {
					if (either.getCondition() == value) return false;
				}
				case BinaryTree sum -> {
					ExpressionTree other = sum.getLeftOperand() == value ? sum.getRightOperand() : sum.getLeftOperand();
					boolean isCompared = COMPARISONS.contains(sum.getKind());
					if (!isCompared && !CALCULATIONS.contains(sum.getKind())) return false;
					if (code.hasFraction(code.typeOf(other))) return true;
					if (isCompared) return false;
					// x / 16 * 16 is there to make it rounder.
					if (sum.getKind() == Tree.Kind.MULTIPLY && code.textOf(other).equals(code.textOf(division.getRightOperand()))) return false;
				}
				case VariableTree _, TypeCastTree _ -> {
					return code.hasFraction(code.typeOf(user));
				}
				case AssignmentTree assignment -> {
					return code.hasFraction(code.typeOf(assignment.getVariable()));
				}
				case CompoundAssignmentTree assignment -> {
					return code.hasFraction(code.typeOf(assignment.getVariable()));
				}
				case ReturnTree _ -> {
					MethodTree method = code.runnersOf(at).isEmpty() ? AnalyzedCode.methodAround(at) : null;
					return method != null && code.hasFraction(code.typeOf(method.getReturnType()));
				}
				case MethodInvocationTree call -> {
					return isFraction(code.methodOf(call), call.getArguments(), value);
				}
				case NewClassTree made -> {
					return code.elementOf(made) instanceof ExecutableElement constructor && isFraction(constructor, made.getArguments(), value);
				}
				default -> {
					return false;
				}
			}
			value = user;
		}
		return false;
	}

	private boolean isFraction(ExecutableElement method, List<? extends ExpressionTree> arguments, Tree value) {
		int number = arguments.indexOf(value);
		return method != null && number >= 0 && code.hasFraction(code.parameterOf(method, number));
	}

	/** What a value is that's only made of numbers in the code. Null for others. */
	private static Long constant(ExpressionTree value) {
		return switch (value) {
			case LiteralTree literal when literal.getValue() instanceof Integer || literal.getValue() instanceof Long -> ((Number) literal.getValue()).longValue();
			case ParenthesizedTree brackets -> constant(brackets.getExpression());
			case BinaryTree sum -> {
				Long left = constant(sum.getLeftOperand());
				Long right = constant(sum.getRightOperand());
				if (left == null || right == null) yield null;
				yield switch (sum.getKind()) {
					case PLUS -> left + right;
					case MINUS -> left - right;
					case MULTIPLY -> left * right;
					case DIVIDE -> right == 0 ? null : (Long) (left / right);
					default -> null;
				};
			}
			default -> null;
		};
	}

	/** 1000 * 60 * 60 * 24 * 30 */
	Tip tooBig(BinaryTree product, TreePath path) {
		if (product.getKind() != Tree.Kind.MULTIPLY || path.getParentPath().getLeaf() instanceof BinaryTree parent && constant(parent) != null) return null;
		Long result = constant(product);
		if (result == null || code.typeOf(product).getKind() != javax.lang.model.type.TypeKind.INT || result == result.intValue()) return null;
		ExpressionTree first = product;
		while (first instanceof BinaryTree inner) first = inner.getLeftOperand();
		return new Tip(code.startOf(product), "This is too big for an int, so it's " + result.intValue() + ". Write " + code.textOf(first) + "L at the start.");
	}

	/** (int) Math.random() * 10 */
	Tip random(TypeCastTree cast, TreePath path) {
		if (!code.isWhole(code.typeOf(cast)) || !(cast.getExpression() instanceof MethodInvocationTree call)) return null;
		ExecutableElement method = code.methodOf(call);
		if (method == null || !method.getSimpleName().contentEquals("random") || !AnalyzedCode.ownerOf(method).equals("java.lang.Math")) return null;
		Long most = path.getParentPath().getLeaf() instanceof BinaryTree product && product.getKind() == Tree.Kind.MULTIPLY && product.getLeftOperand() == cast
				? constant(product.getRightOperand()) : null;
		return new Tip(code.startOf(cast), "This is always 0, because Math.random() is less than 1. Use random(1, " + (most == null ? 10 : most) + ").");
	}

	/** if (coins > 5); */
	Tip nothingToDo(StatementTree statement, String what) {
		if (!(statement instanceof EmptyStatementTree)) return null;
		String then = what.equals("if") ? "always runs" : "only runs once";
		return new Tip(code.startOf(statement), "This ; ends the " + what + ", so the code below it " + then + ". Take it away.");
	}

	/** A case without break at the end. */
	Tip goesOn(SwitchTree tree) {
		List<? extends CaseTree> cases = tree.getCases();
		for (int i = 0; i < cases.size() - 1; i++) {
			CaseTree each = cases.get(i);
			if (each.getCaseKind() != CaseTree.CaseKind.STATEMENT || each.getStatements().isEmpty()) continue;
			StatementTree last = each.getStatements().getLast();
			if (!isEnd(last)) return new Tip(code.startOf(last), "There's no break; after this, so the code of the next case runs too.");
		}
		return null;
	}

	/** Whether what's behind it doesn't run. When that isn't clear, it's true. */
	private static boolean isEnd(StatementTree statement) {
		return switch (statement) {
			case BlockTree block -> !block.getStatements().isEmpty() && isEnd(block.getStatements().getLast());
			case IfTree either -> either.getElseStatement() != null && isEnd(either.getThenStatement()) && isEnd(either.getElseStatement());
			case ExpressionStatementTree _, VariableTree _, EmptyStatementTree _ -> false;
			default -> true;
		};
	}
}
