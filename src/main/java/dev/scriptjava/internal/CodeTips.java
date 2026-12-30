package dev.scriptjava.internal;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BindingPatternTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.InstanceOfTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.SwitchTree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;
import javax.tools.JavaFileObject;

/**
 * Finds code that Java takes, but that does something else than it looks like. It has to be sure of that: a wrong tip is worse
 * than none. With "// ok" at the end of a line, nobody hears about it.
 */
final class CodeTips extends TreePathScanner<Void, Void> implements TaskListener {
	/**
	 * @param at the place in what the compiler got
	 * @param text whole sentences
	 */
	record Tip(int at, String text) {}

	private static final Pattern ON_PURPOSE = Pattern.compile("//\\s*(?i:ok)\\b");
	/** What the code of /script run is in. */
	private static final String TYPED = "dev.scriptjava.TypedCode";

	private final JavacTask task;
	private final Function<JavaFileObject, ScriptSource> sources;
	private final List<CompileError> found = new ArrayList<>();
	private ScriptSource source;
	private TextTips texts;
	private CompareTips comparisons;
	private ResultTips results;
	private RunTips runs;
	private ChangeTips changes;
	private EventTips events;
	/** Null for typed code. That runs once, and mostly for someone who knows what's there. */
	private NothingTips nothings;

	/** @param sources gives the script that something is about, or null */
	CodeTips(JavacTask task, Function<JavaFileObject, ScriptSource> sources) {
		this.task = task;
		this.sources = sources;
	}

	/** After this the compiler changes the code to something that's easier to compile. */
	@Override
	public void finished(TaskEvent event) {
		if (event.getKind() != TaskEvent.Kind.ANALYZE || event.getTypeElement() == null) return;
		source = sources.apply(event.getSourceFile());
		if (source == null) return;
		try {
			CompilationUnitTree unit = event.getCompilationUnit();
			AnalyzedCode code = new AnalyzedCode(task, unit, source.compiledText());
			texts = new TextTips(code);
			comparisons = new CompareTips(code);
			results = new ResultTips(code);
			runs = new RunTips(code);
			changes = new ChangeTips(code);
			events = new EventTips(code);
			nothings = event.getTypeElement().getSuperclass().toString().equals(TYPED) ? null : new NothingTips(code);
			TreePath type = Trees.instance(task).getPath(event.getTypeElement());
			if (type != null) scan(type, null);
		} catch (RuntimeException | StackOverflowError e) {
			// The script works without tips too. Only tests want to know.
			assert false : stackTrace(e);
		}
	}

	static String stackTrace(Throwable error) {
		StringWriter text = new StringWriter();
		error.printStackTrace(new PrintWriter(text));
		return text.toString();
	}

	/** The ones from the top to the bottom. */
	List<CompileError> found() {
		return found.stream().distinct().sorted(Comparator.comparing(CompileError::file).thenComparingInt(CompileError::line).thenComparingInt(CompileError::column)).toList();
	}

	private void add(Tip tip) {
		if (tip == null) return;
		int line = source.lineAt(tip.at);
		if (!ON_PURPOSE.matcher(source.line(line)).find()) {
			found.add(new CompileError(source.fileName(), line, source.columnAt(tip.at), tip.text, source.line(line)));
		}
	}

	@Override
	public Void visitMethodInvocation(MethodInvocationTree call, Void nothing) {
		add(texts.colors(call));
		add(texts.formatted(call, getCurrentPath()));
		add(comparisons.neverEqual(call));
		add(runs.waiting(call, getCurrentPath()));
		add(runs.again(call, getCurrentPath()));
		add(runs.tooLate(call, getCurrentPath()));
		add(events.noPlayer(call, getCurrentPath()));
		return super.visitMethodInvocation(call, nothing);
	}

	@Override
	public Void visitMemberSelect(MemberSelectTree select, Void nothing) {
		if (nothings != null) add(nothings.used(select, getCurrentPath()));
		return super.visitMemberSelect(select, nothing);
	}

	@Override
	public Void visitBinary(BinaryTree tree, Void nothing) {
		add(comparisons.sameObject(tree));
		add(texts.object(tree, getCurrentPath()));
		add(results.division(tree, getCurrentPath()));
		add(results.tooBig(tree, getCurrentPath()));
		add(events.noPlayer(tree, getCurrentPath()));
		return super.visitBinary(tree, nothing);
	}

	@Override
	public Void visitExpressionStatement(ExpressionStatementTree statement, Void nothing) {
		add(results.unused(statement));
		add(changes.lost(statement));
		return super.visitExpressionStatement(statement, nothing);
	}

	@Override
	public Void visitVariable(VariableTree variable, Void nothing) {
		if (variable.getInitializer() != null) {
			if (nothings != null) nothings.variable(Trees.instance(task).getElement(getCurrentPath()), variable.getInitializer());
			add(changes.notGivenBack(variable, variable.getInitializer(), getCurrentPath()));
		}
		return super.visitVariable(variable, nothing);
	}

	@Override
	public Void visitInstanceOf(InstanceOfTree check, Void nothing) {
		if (check.getPattern() instanceof BindingPatternTree pattern) add(changes.notGivenBack(pattern.getVariable(), check.getExpression(), getCurrentPath()));
		add(events.noPlayer(check, getCurrentPath()));
		return super.visitInstanceOf(check, nothing);
	}

	@Override
	public Void visitTypeCast(TypeCastTree cast, Void nothing) {
		add(results.random(cast, getCurrentPath()));
		add(events.noPlayer(cast, getCurrentPath()));
		return super.visitTypeCast(cast, nothing);
	}

	@Override
	public Void visitIf(IfTree tree, Void nothing) {
		add(results.nothingToDo(tree.getThenStatement(), "if"));
		return super.visitIf(tree, nothing);
	}

	@Override
	public Void visitForLoop(ForLoopTree loop, Void nothing) {
		add(results.nothingToDo(loop.getStatement(), "loop"));
		return super.visitForLoop(loop, nothing);
	}

	@Override
	public Void visitWhileLoop(WhileLoopTree loop, Void nothing) {
		add(results.nothingToDo(loop.getStatement(), "loop"));
		return super.visitWhileLoop(loop, nothing);
	}

	@Override
	public Void visitEnhancedForLoop(EnhancedForLoopTree loop, Void nothing) {
		add(results.nothingToDo(loop.getStatement(), "loop"));
		add(changes.whileLooping(loop, getCurrentPath()));
		return super.visitEnhancedForLoop(loop, nothing);
	}

	@Override
	public Void visitSwitch(SwitchTree tree, Void nothing) {
		add(results.goesOn(tree));
		return super.visitSwitch(tree, nothing);
	}

	@Override
	public Void visitCase(CaseTree each, Void nothing) {
		add(events.noPlayer(each, getCurrentPath()));
		return super.visitCase(each, nothing);
	}
}
