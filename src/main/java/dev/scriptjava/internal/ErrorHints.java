package dev.scriptjava.internal;

import com.sun.source.util.JavacTask;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;

/**
 * Says what to do about errors in scripts. Some of that needs to know which classes and methods there are, and the compiler
 * only tells that while it works. So this listens to it.
 */
final class ErrorHints implements TaskListener {
	private static final String ERROR = "compiler.err.";

	private final Supplier<List<Diagnostic<? extends JavaFileObject>>> problems;
	private final Function<JavaFileObject, ScriptSource> sources;
	private final NameHints names;
	/** What's in the files, without texts and comments. */
	private final Map<ScriptSource, BareCode> codes = new HashMap<>();
	private final Map<Diagnostic<?>, String> hints = new HashMap<>();
	private int looked;

	/**
	 * @param problems everything that the compiler found until now
	 * @param sources gives the script that something is about, or null
	 * @param classes gives the full names of the classes in jars that have a short name
	 */
	ErrorHints(JavacTask task, Supplier<List<Diagnostic<? extends JavaFileObject>>> problems, Function<JavaFileObject, ScriptSource> sources,
			Function<String, Collection<String>> classes) {
		this.problems = problems;
		this.sources = sources;
		names = new NameHints(task.getElements(), task.getTypes(), classes);
	}

	@Override
	public void finished(TaskEvent event) {
		if (event.getKind() == TaskEvent.Kind.ENTER || event.getKind() == TaskEvent.Kind.ANALYZE) look();
	}

	private void look() {
		List<Diagnostic<? extends JavaFileObject>> all = problems.get();
		for (; looked < all.size(); looked++) {
			Diagnostic<? extends JavaFileObject> problem = all.get(looked);
			if (problem.getKind() != Diagnostic.Kind.ERROR) continue;
			try {
				String hint = find(problem);
				if (!hint.isEmpty()) hints.put(problem, hint);
			} catch (RuntimeException e) {
				// Then it's only the error. What the compiler says about it still counts. Only tests want to know.
				assert false : CodeTips.stackTrace(e);
			}
		}
	}

	private String find(Diagnostic<? extends JavaFileObject> problem) {
		ScriptSource source = sources.apply(problem.getSource());
		if (source == null || problem.getPosition() == Diagnostic.NOPOS || !problem.getCode().startsWith(ERROR)) return "";
		String error = problem.getCode().substring(ERROR.length());
		String message = problem.getMessage(Locale.ENGLISH);
		int at = source.inFile((int) problem.getPosition());
		if (SyntaxHints.isSyntaxError(error)) return new SyntaxHints(source.text()).of(error, message, at);
		String arguments = CompilerMessage.argumentsHint(message);
		if (!arguments.isEmpty()) return arguments;
		BareCode code = codes.computeIfAbsent(source, file -> new BareCode(file.text()));
		return error.startsWith("cant.resolve") ? names.of(message, code, at) : TypeHints.of(error, message, code, at);
	}

	/** What to do about it, or "". */
	String of(Diagnostic<? extends JavaFileObject> problem) {
		look();
		return hints.getOrDefault(problem, "");
	}

	/**
	 * Leaves out what only comes from another mistake. When code isn't Java, the compiler doesn't know how to go on after that,
	 * and finds things that aren't wrong.
	 */
	List<Diagnostic<? extends JavaFileObject>> withoutConsequences(List<Diagnostic<? extends JavaFileObject>> errors) {
		Set<JavaFileObject> explained = new HashSet<>();
		return errors.stream().filter(problem -> {
			boolean isSyntax = problem.getCode().startsWith(ERROR) && SyntaxHints.isSyntaxError(problem.getCode().substring(ERROR.length()));
			if (!isSyntax || problem.getSource() == null) return true;
			if (explained.contains(problem.getSource())) return false;
			if (!of(problem).isEmpty()) explained.add(problem.getSource());
			return true;
		}).toList();
	}
}
