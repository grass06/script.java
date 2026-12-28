package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.internal.CompileResult;
import dev.scriptjava.internal.ScriptCompiler;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ExamplesTest {
	@Test
	void everyExampleCompiles() throws IOException {
		Map<String, String> examples = Examples.all();
		assertTrue(examples.keySet().containsAll(List.of("Welcome", "Hello", "EveryEvent")), examples.keySet().toString());
		try (ScriptCompiler compiler = new ScriptCompiler(TestClasspath.paths())) {
			CompileResult shared = compiler.compile(Examples.shared(), Map.of());
			assertEquals(List.of(), shared.errors());
			assertTrue(shared.classes().containsKey("Coins"), shared.classes().keySet().toString());
			examples.forEach((name, code) -> {
				CompileResult result = compiler.compile(Map.of(name, code), shared.classes());
				assertEquals(List.of(), result.errors(), name);
				// They don't look like a mistake either.
				assertEquals(List.of(), result.tips(), name);
			});
		}
	}

	/** The ones that only fail when they run need a server, see ServerE2ETest. */
	@Test
	void mistakesSayWhatsInTheDocs() throws IOException {
		int found = 0;
		try (ScriptCompiler compiler = new ScriptCompiler(TestClasspath.paths())) {
			for (Examples.Mistake mistake : Examples.mistakes()) {
				CompileResult result = compiler.compile(Map.of("Hello", mistake.code()), Map.of());
				boolean isTip = mistake.says().getFirst().startsWith("Tip for ");
				if (result.ok() && !isTip) continue;
				found++;
				List<String> says = isTip ? result.tips().stream().flatMap(tip -> ErrorReporter.formatTip(tip).stream()).toList()
						: result.errors().stream().flatMap(error -> ErrorReporter.formatCompileError(error).stream()).toList();
				assertEquals(mistake.says(), says.subList(0, Math.min(mistake.says().size(), says.size())));
			}
		}
		assertTrue(found > 5, found + " mistakes");
	}
}
