package dev.scriptjava.internal;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import dev.scriptjava.internal.CodeTips.Tip;
import java.util.List;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/** About things that are compared in a way that never works. */
final class CompareTips {
	/** Two of these can be equal, and still be two objects. */
	private static final List<String> VALUES = List.of("java.lang.String", "java.lang.Number", "java.util.UUID", "java.time.Duration", "java.time.temporal.Temporal",
			"org.bukkit.Location", "org.bukkit.util.Vector", "org.bukkit.inventory.ItemStack", "org.bukkit.block.Block", "org.bukkit.block.data.BlockData",
			"org.bukkit.Chunk", "net.kyori.adventure.key.Key", "net.kyori.adventure.text.Component");

	private final AnalyzedCode code;

	CompareTips(AnalyzedCode code) {
		this.code = code;
	}

	/** name == "Steve" */
	Tip sameObject(BinaryTree tree) {
		boolean isEqual = tree.getKind() == Tree.Kind.EQUAL_TO;
		if (!isEqual && tree.getKind() != Tree.Kind.NOT_EQUAL_TO) return null;
		TypeMirror left = code.typeOf(tree.getLeftOperand());
		TypeMirror right = code.typeOf(tree.getRightOperand());
		// Null has a kind of its own, and with a normal number == is right.
		if (left == null || right == null || left.getKind() != TypeKind.DECLARED || right.getKind() != TypeKind.DECLARED) return null;
		if (VALUES.stream().noneMatch(name -> code.isA(left, name) || code.isA(right, name))) return null;
		String better = (isEqual ? "" : "!") + operand(tree.getLeftOperand()) + ".equals(" + code.shortTextOf(tree.getRightOperand(), "...") + ")";
		int at = code.endOf(tree.getLeftOperand());
		int operator = code.bareText(at, code.startOf(tree.getRightOperand())).indexOf(isEqual ? "==" : "!=");
		return new Tip(at + Math.max(operator, 0), (isEqual ? "==" : "!=") + " only looks if it's the same object, and not what's in it. Use " + better + ".");
	}

	private String operand(ExpressionTree value) {
		String text = code.shortTextOf(value, "...");
		boolean isSimple = value instanceof LiteralTree || value instanceof IdentifierTree || value instanceof MemberSelectTree || value instanceof ArrayAccessTree
				|| value instanceof MethodInvocationTree || value instanceof ParenthesizedTree || text.equals("...");
		return isSimple ? text : "(" + text + ")";
	}

	/** block.getType().equals("STONE"), or uuids.contains(player) */
	Tip neverEqual(MethodInvocationTree call) {
		ExecutableElement method = code.methodOf(call);
		ExpressionTree receiver = AnalyzedCode.receiverOf(call);
		if (method == null || receiver == null || method.getParameters().isEmpty() || !AnalyzedCode.isObject(method.getParameters().getFirst().asType())) return null;
		ExpressionTree argument = call.getArguments().getFirst();
		String name = method.getSimpleName().toString();
		if (name.equals("equals")) {
			boolean isStatic = AnalyzedCode.ownerOf(method).equals("java.util.Objects");
			return isStatic ? neverEqual(call, argument, call.getArguments().get(1)) : neverEqual(call, receiver, argument);
		}
		TypeMirror type = code.typeOf(receiver);
		TypeMirror key = code.parameterOf(type, "java.util.Map", "put", 0);
		TypeMirror wanted = switch (name) {
			case "get", "containsKey", "getOrDefault" -> key;
			case "containsValue" -> code.parameterOf(type, "java.util.Map", "put", 1);
			case "contains", "indexOf", "lastIndexOf" -> code.parameterOf(type, "java.util.Collection", "add", 0);
			case "remove" -> key != null ? key : code.parameterOf(type, "java.util.Collection", "add", 0);
			default -> null;
		};
		TypeMirror given = code.typeOf(argument);
		if (wanted == null || given == null || given.getKind() == TypeKind.NULL || code.canBeBoth(wanted, given)) return null;
		String hint = TypeHints.conversion(code.nameOf(given), code.nameOf(wanted), code.shortTextOf(argument, "it"));
		return new Tip(code.startOf(argument), "This never finds anything: " + code.shortTextOf(receiver, "it") + " is for " + code.nameOf(wanted) + ", and this is "
				+ withArticle(code.nameOf(given)) + "." + (hint.isEmpty() ? "" : " " + hint));
	}

	private Tip neverEqual(MethodInvocationTree call, ExpressionTree one, ExpressionTree other) {
		TypeMirror left = code.typeOf(one);
		TypeMirror right = code.typeOf(other);
		if (left == null || right == null || left.getKind() == TypeKind.NULL || right.getKind() == TypeKind.NULL || code.canBeBoth(left, right)) return null;
		String a = code.nameOf(left);
		String b = code.nameOf(right);
		String hint = a.equals("String") ? withText(b, other, one) : b.equals("String") ? withText(a, one, other)
				: first(TypeHints.conversion(a, b, code.shortTextOf(one, "it")), TypeHints.conversion(b, a, code.shortTextOf(other, "it")));
		return new Tip(code.startOf(call), "This is never true: one is " + withArticle(a) + ", and the other one " + withArticle(b) + "." + (hint.isEmpty() ? "" : " " + hint));
	}

	/** Mostly it's the name of the other one that someone wants to know. A material is better as it is. */
	private String withText(String type, ExpressionTree value, ExpressionTree text) {
		String constant = TypeHints.conversion("String", type, code.shortTextOf(text, "it"));
		return constant.startsWith("Write ") ? constant : first(TypeHints.conversion(type, "String", code.shortTextOf(value, "it")), constant);
	}

	private static String first(String one, String other) {
		return one.isEmpty() ? other : one;
	}

	private static String withArticle(String type) {
		return ("AEIO".indexOf(type.charAt(0)) >= 0 ? "an " : "a ") + type;
	}
}
