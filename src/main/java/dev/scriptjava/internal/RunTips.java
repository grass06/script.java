package dev.scriptjava.internal;

import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.SynchronizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import dev.scriptjava.internal.AnalyzedCode.Runner;
import dev.scriptjava.internal.CodeTips.Tip;
import java.util.List;
import java.util.Set;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;

/** About code that runs at the wrong time: too often, too late, or while the server waits for it. */
final class RunTips {
	private static final int MILLIS_PER_TICK = 50;
	/** Their code runs only once for each time they're used. */
	private static final Set<String> ONCE = Set.of("later", "async", "sync", "steps", "fetch", "ask", "confirm", "standStill", "askForItems");
	/** What they add stays until the script is loaded again. */
	private static final Set<String> STAY = Set.of("on", "command", "playerCommand", "everyDay", "placeholder", "chatFormat", "website");
	/** These run their code when the event is over. */
	private static final Set<String> AFTERWARDS = Set.of("later", "every", "async", "sync", "fetch");
	/** Their code may run on a thread where waiting is fine. */
	private static final Set<String> OTHER_THREADS = Set.of("async", "placeholder", "chatFormat", "website");

	private final AnalyzedCode code;

	RunTips(AnalyzedCode code) {
		this.code = code;
	}

	/** Thread.sleep(1000), or wait(20) */
	Tip waiting(MethodInvocationTree call, TreePath path) {
		ExecutableElement method = code.methodOf(call);
		if (method == null) return null;
		String name = method.getSimpleName().toString();
		String owner = AnalyzedCode.ownerOf(method);
		boolean isWait = name.equals("wait") && owner.equals("java.lang.Object") && AnalyzedCode.receiverOf(call) == null && !isSynchronized(path);
		if (!isWait && !(name.equals("sleep") && owner.equals("java.lang.Thread"))) return null;
		List<Runner> runners = code.runnersOf(path);
		if (!isWait && !isOnMainThread(runners, path)) return null;
		String ticks = "ticks";
		if (!call.getArguments().isEmpty() && call.getArguments().getFirst() instanceof LiteralTree literal && literal.getValue() instanceof Number number) {
			ticks = "" + (isWait ? number.longValue() : Math.max(1, number.longValue() / MILLIS_PER_TICK));
		}
		boolean isInSteps = !runners.isEmpty() && runners.getFirst().method().equals("steps");
		return new Tip(code.startOf(call), (isWait ? "wait is for something else in Java. " : "The whole server stops for that long. ")
				+ (isInSteps ? "Use pause(" + ticks + ")." : "Use later(" + ticks + ", () -> { ... }), or pause(" + ticks + ") in steps(() -> { ... })."));
	}

	private static boolean isSynchronized(TreePath path) {
		for (TreePath at = path; at != null; at = at.getParentPath()) if (at.getLeaf() instanceof SynchronizedTree) return true;
		return false;
	}

	private boolean isOnMainThread(List<Runner> runners, TreePath path) {
		if (runners.isEmpty()) {
			MethodTree method = AnalyzedCode.methodAround(path);
			return method != null && method.getName().contentEquals("load");
		}
		// Events like AsyncChatEvent have a thread of their own.
		return runners.stream().allMatch(runner -> runner.isOurs() && !OTHER_THREADS.contains(runner.method())
				&& !(runner.method().equals("on") && code.textOf(runner.call().getArguments().getFirst()).matches("(?:\\w+\\.)*Async\\w+\\.class")));
	}

	/** An event or a command in the code of another one. */
	Tip again(MethodInvocationTree call, TreePath path) {
		ExecutableElement method = code.methodOf(call);
		if (method == null || !code.isOurs(method)) return null;
		String name = method.getSimpleName().toString();
		boolean isTimer = name.equals("every") && isUnused(path) && call.getArguments().getLast() instanceof LambdaExpressionTree timer && timer.getParameters().isEmpty();
		if (!isTimer && !(STAY.contains(name) && AnalyzedCode.ownerOf(method).equals("dev.scriptjava.Script"))) return null;
		boolean runsAgain = code.runnersOf(path).stream().anyMatch(runner -> runner.isOurs() && !ONCE.contains(runner.method()));
		if (!runsAgain) return null;
		return new Tip(code.startOf(call), isTimer
				? "This starts one more timer each time, and none of them stops. Put it directly in load(), or stop it with timer -> { ... timer.cancel(); }."
				: "This adds one more each time the code runs, and all of them stay. Put " + name + "(...) directly in load().");
	}

	/** Whether nothing can stop it later. */
	private static boolean isUnused(TreePath path) {
		Tree user = path.getParentPath().getLeaf();
		return user instanceof ExpressionStatementTree || user instanceof LambdaExpressionTree;
	}

	/** on(SomeEvent.class, event -> later(1, () -> event.setCancelled(true))) */
	Tip tooLate(MethodInvocationTree call, TreePath path) {
		ExecutableElement method = code.methodOf(call);
		ExpressionTree receiver = AnalyzedCode.receiverOf(call);
		if (method == null || !(receiver instanceof IdentifierTree) || !method.getSimpleName().toString().startsWith("set")
				|| !code.isA(code.typeOf(receiver), "org.bukkit.event.Event")) return null;
		Element event = code.elementOf(receiver);
		String late = null;
		for (Runner runner : code.runnersOf(path)) {
			if (!runner.isOurs()) return null;
			boolean isItsEvent = runner.method().equals("on") && runner.code().getParameters().stream().anyMatch(parameter -> event.equals(code.elementOf(parameter)));
			if (isItsEvent) return late == null ? null
					: new Tip(code.startOf(call), "The event is over by then, so this does nothing. Do it before " + late + "(...).");
			if (AFTERWARDS.contains(runner.method())) late = runner.method();
		}
		return null;
	}
}
