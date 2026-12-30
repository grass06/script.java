package dev.scriptjava.internal;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.InstanceOfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

/** The code of a script after the compiler found out which type everything has, and which method is meant. */
final class AnalyzedCode {
	private static final String OURS = "dev.scriptjava";
	private static final int LONGEST = 40;

	/**
	 * Something that runs the code around a place later, like {@code on(PlayerJoinEvent.class, event -> { ... })}.
	 *
	 * @param method like "on". Empty when it isn't one of script.java
	 * @param call null when it isn't a method
	 */
	record Runner(String method, LambdaExpressionTree code, MethodInvocationTree call) {
		boolean isOurs() {
			return !method.isEmpty();
		}
	}

	private final Trees trees;
	private final Types types;
	private final Elements elements;
	private final SourcePositions positions;
	private final CompilationUnitTree unit;
	private final TreePath start;
	private final String text;
	private final Map<String, TypeMirror> known = new HashMap<>();

	/** @param text what the compiler got */
	AnalyzedCode(JavacTask task, CompilationUnitTree unit, String text) {
		trees = Trees.instance(task);
		types = task.getTypes();
		elements = task.getElements();
		positions = trees.getSourcePositions();
		this.unit = unit;
		this.text = text;
		start = new TreePath(unit);
	}

	/** Where it starts in what the compiler got. */
	int startOf(Tree tree) {
		return (int) positions.getStartPosition(unit, tree);
	}

	int endOf(Tree tree) {
		return (int) positions.getEndPosition(unit, tree);
	}

	/** How it's written. */
	String textOf(Tree tree) {
		int from = startOf(tree);
		int to = endOf(tree);
		return from < 0 || to < from ? "" : text.substring(from, to);
	}

	/** How it's written, or the other text when that's too long for a message. */
	String shortTextOf(Tree tree, String otherwise) {
		String written = textOf(tree);
		return written.isEmpty() || written.length() > LONGEST || written.contains("\n") ? otherwise : written;
	}

	/** What's between two places in what the compiler got, without texts and comments. */
	String bareText(int from, int to) {
		return new BareCode(text.substring(from, to)).code();
	}

	/** Null when the compiler doesn't know it. */
	TypeMirror typeOf(Tree tree) {
		return tree == null ? null : trees.getTypeMirror(new TreePath(start, tree));
	}

	/** What a name stands for, or null. */
	Element elementOf(Tree tree) {
		return trees.getElement(new TreePath(start, tree));
	}

	/** Null when it isn't a method. */
	ExecutableElement methodOf(MethodInvocationTree call) {
		return elementOf(call.getMethodSelect()) instanceof ExecutableElement method ? method : null;
	}

	/** The object that a method belongs to in the code, like "player" in player.getName(). Null when there's none. */
	static ExpressionTree receiverOf(MethodInvocationTree call) {
		return call.getMethodSelect() instanceof MemberSelectTree select ? select.getExpression() : null;
	}

	/** Without the brackets and casts around it. */
	static ExpressionTree inside(ExpressionTree value) {
		return switch (value) {
			case ParenthesizedTree brackets -> inside(brackets.getExpression());
			case TypeCastTree cast -> inside(cast.getExpression());
			case null, default -> value;
		};
	}

	/** Like "org.bukkit.entity.Player". */
	static String ownerOf(ExecutableElement method) {
		return ((TypeElement) method.getEnclosingElement()).getQualifiedName().toString();
	}

	boolean isOurs(ExecutableElement method) {
		return elements.getPackageOf(method).getQualifiedName().contentEquals(OURS);
	}

	/** Whether it's this class, or one that extends it. */
	boolean isA(TypeMirror type, String className) {
		if (type == null || type.getKind() != TypeKind.DECLARED && type.getKind() != TypeKind.TYPEVAR && type.getKind() != TypeKind.INTERSECTION) return false;
		TypeMirror wanted = known.computeIfAbsent(className, name -> {
			TypeElement element = elements.getTypeElement(name);
			return element == null ? types.getNullType() : types.erasure(element.asType());
		});
		return wanted.getKind() == TypeKind.DECLARED && types.isSubtype(types.erasure(type), wanted);
	}

	static boolean isObject(TypeMirror type) {
		return type instanceof DeclaredType declared && ((TypeElement) declared.asElement()).getQualifiedName().contentEquals("java.lang.Object");
	}

	boolean isText(TypeMirror type) {
		return isA(type, "java.lang.String");
	}

	/** A number without a part behind the point, also when it's an object like Integer. */
	boolean isWhole(TypeMirror type) {
		return switch (unboxed(type)) {
			case BYTE, SHORT, INT, LONG -> true;
			default -> false;
		};
	}

	boolean hasFraction(TypeMirror type) {
		TypeKind kind = unboxed(type);
		return kind == TypeKind.FLOAT || kind == TypeKind.DOUBLE;
	}

	private TypeKind unboxed(TypeMirror type) {
		if (type == null) return TypeKind.NONE;
		if (type.getKind().isPrimitive()) return type.getKind();
		if (!isA(type, "java.lang.Number")) return TypeKind.NONE;
		try {
			return types.unboxedType(type).getKind();
		} catch (IllegalArgumentException e) {
			// Like BigInteger.
			return TypeKind.NONE;
		}
	}

	/** Like "Player", without its package and what's between < and >. */
	String nameOf(TypeMirror type) {
		return types.erasure(objectOf(type)) instanceof DeclaredType declared ? declared.asElement().getSimpleName().toString() : type.toString();
	}

	/** Integer for int. */
	private TypeMirror objectOf(TypeMirror type) {
		return type.getKind().isPrimitive() ? types.boxedClass(types.getPrimitiveType(type.getKind())).asType() : type;
	}

	/** Whether the same object can be of both types. When that isn't clear it's true. */
	boolean canBeBoth(TypeMirror one, TypeMirror other) {
		if (!(types.erasure(objectOf(one)) instanceof DeclaredType a) || !(types.erasure(objectOf(other)) instanceof DeclaredType b)) return true;
		if (types.isSubtype(a, b) || types.isSubtype(b, a)) return true;
		boolean isInterface = a.asElement().getKind().isInterface();
		boolean isOtherInterface = b.asElement().getKind().isInterface();
		if (isInterface == isOtherInterface) return isInterface;
		Element type = (isInterface ? b : a).asElement();
		return type.getKind() != ElementKind.ENUM && !type.getModifiers().contains(Modifier.FINAL);
	}

	/**
	 * What goes in a list or a map, by the method that puts it in there.
	 *
	 * @param type of the list
	 * @param of the class that has the method, like java.util.Map
	 * @param number which parameter it is, from 0
	 * @return null when it isn't one of those
	 */
	TypeMirror parameterOf(TypeMirror type, String of, String method, int number) {
		if (!(type instanceof DeclaredType declared) || !isA(type, of)) return null;
		return ElementFilter.methodsIn(elements.getTypeElement(of).getEnclosedElements()).stream()
				.filter(each -> each.getSimpleName().contentEquals(method)).findFirst()
				.map(each -> ((ExecutableType) types.asMemberOf(declared, each)).getParameterTypes().get(number)).orElse(null);
	}

	/** The type that a method wants for an argument, also when it takes any number of them. */
	TypeMirror parameterOf(ExecutableElement method, int number) {
		List<? extends VariableElement> parameters = method.getParameters();
		if (parameters.isEmpty()) return null;
		boolean isLast = number >= parameters.size() - 1;
		TypeMirror type = parameters.get(Math.min(number, parameters.size() - 1)).asType();
		return isLast && method.isVarArgs() && type instanceof javax.lang.model.type.ArrayType array ? array.getComponentType() : type;
	}

	/** Every method that something has, also the ones from what it extends. */
	List<ExecutableElement> methodsOf(TypeMirror type) {
		return types.erasure(type) instanceof DeclaredType declared
				? ElementFilter.methodsIn(elements.getAllMembers((TypeElement) declared.asElement())) : List.of();
	}

	/** The texts in the code that become this value, also the parts of one with + in it, or what a lambda gives. */
	List<LiteralTree> textsIn(ExpressionTree value) {
		List<LiteralTree> found = new ArrayList<>();
		addTexts(value, found);
		return found;
	}

	private void addTexts(ExpressionTree value, List<LiteralTree> found) {
		switch (value) {
			case LiteralTree literal when literal.getValue() instanceof String -> found.add(literal);
			case BinaryTree sum when isText(typeOf(sum)) -> {
				addTexts(sum.getLeftOperand(), found);
				addTexts(sum.getRightOperand(), found);
			}
			case ParenthesizedTree brackets -> addTexts(brackets.getExpression(), found);
			case ConditionalExpressionTree either -> {
				addTexts(either.getTrueExpression(), found);
				addTexts(either.getFalseExpression(), found);
			}
			case MethodInvocationTree call -> {
				ExecutableElement method = methodOf(call);
				if (method == null) return;
				// "...".formatted(...), or List.of("...")
				if (isText(method.getReturnType()) && receiverOf(call) != null) addTexts(receiverOf(call), found);
				else if (isA(typeOf(call), "java.util.List")) call.getArguments().forEach(argument -> addTexts(argument, found));
			}
			case LambdaExpressionTree lambda when lambda.getBody() instanceof ExpressionTree body -> addTexts(body, found);
			case LambdaExpressionTree lambda -> new TreeScanner<Void, Void>() {
				@Override
				public Void visitReturn(ReturnTree end, Void nothing) {
					addTexts(end.getExpression(), found);
					return null;
				}

				@Override
				public Void visitLambdaExpression(LambdaExpressionTree other, Void nothing) {
					return null;
				}

				@Override
				public Void visitClass(ClassTree other, Void nothing) {
					return null;
				}
			}.scan(lambda.getBody(), null);
			case null, default -> {}
		}
	}

	/** What runs the code at this place, from the inside to the outside. */
	List<Runner> runnersOf(TreePath path) {
		List<Runner> runners = new ArrayList<>();
		for (TreePath at = path; at != null; at = at.getParentPath()) {
			if (at.getLeaf() instanceof LambdaExpressionTree lambda) {
				Tree user = at.getParentPath().getLeaf();
				ExecutableElement method = user instanceof MethodInvocationTree call ? methodOf(call) : null;
				boolean isOurs = method != null && isOurs(method);
				runners.add(new Runner(isOurs ? method.getSimpleName().toString() : "", lambda, method == null ? null : (MethodInvocationTree) user));
			} else if (at.getLeaf() instanceof MethodTree && at.getParentPath().getParentPath().getLeaf() instanceof NewClassTree) {
				// Like new Runnable() { public void run() { ... } }
				runners.add(new Runner("", null, null));
			}
		}
		return runners;
	}

	/** The method around a place, or null. */
	static MethodTree methodAround(TreePath path) {
		for (TreePath at = path; at != null; at = at.getParentPath()) if (at.getLeaf() instanceof MethodTree method) return method;
		return null;
	}

	/** The code around a place that runs in one go: of an event or a command, or else the whole method. */
	Tree codeAround(TreePath path) {
		List<Runner> runners = runnersOf(path);
		LambdaExpressionTree outermost = runners.isEmpty() ? null : runners.getLast().code();
		return outermost != null ? outermost : methodAround(path);
	}

	/** Whether it's the name of this variable. */
	boolean isVariable(Tree tree, Element variable) {
		return tree instanceof IdentifierTree && variable != null && variable.equals(elementOf(tree));
	}

	/** Every place that has the name of this variable. */
	List<TreePath> usesOf(Element variable) {
		List<TreePath> uses = new ArrayList<>();
		new TreePathScanner<Void, Void>() {
			@Override
			public Void visitIdentifier(IdentifierTree name, Void nothing) {
				if (isVariable(name, variable)) uses.add(getCurrentPath());
				return null;
			}
		}.scan(start, null);
		return uses;
	}

	/** Whether a variable gets another value somewhere. */
	boolean isChanged(Element variable) {
		boolean[] isChanged = {false};
		new TreeScanner<Void, Void>() {
			@Override
			public Void visitAssignment(AssignmentTree change, Void nothing) {
				isChanged[0] |= variable.equals(elementOf(change.getVariable()));
				return super.visitAssignment(change, nothing);
			}
		}.scan(unit, null);
		return isChanged[0];
	}

	/** Whether it's a variable in a method that keeps what it has from the start. */
	boolean staysTheSame(Element variable) {
		if (variable == null || variable.getKind() != ElementKind.LOCAL_VARIABLE && variable.getKind() != ElementKind.BINDING_VARIABLE || isChanged(variable)) return false;
		// In code with a mistake it can be made of itself, like int a = a; and following that never ends.
		for (TreePath use : usesOf(variable)) for (Tree around : use) if (around instanceof VariableTree made && variable.equals(elementOf(made))) return false;
		return true;
	}

	/** What such a variable is, also the one in {@code event.getEntity() instanceof LivingEntity mob}. Null when that isn't clear. */
	ExpressionTree valueOf(Element variable) {
		TreePath made = staysTheSame(variable) ? trees.getPath(variable) : null;
		if (made == null) return null;
		if (variable.getKind() == ElementKind.LOCAL_VARIABLE) return ((VariableTree) made.getLeaf()).getInitializer();
		return made.getParentPath().getParentPath().getLeaf() instanceof InstanceOfTree check ? check.getExpression() : null;
	}
}
