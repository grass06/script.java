package dev.scriptjava.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.Examples;
import dev.scriptjava.TestClasspath;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** VS Code has its own compiler. It has to like scripts as they are, without imports. */
class EditorImportsTest {
	private static final String MAIN = "org.eclipse.jdt.internal.compiler.batch.Main";

	/** That compiler. Its classes are changed in here like they are in VS Code. */
	private static final class Compiler extends URLClassLoader {
		private final boolean knowsScripts;

		Compiler(boolean knowsScripts) throws IOException {
			super(new URL[]{Path.of(System.getProperty("scriptjava.editorCompiler")).toUri().toURL()}, ClassLoader.getPlatformClassLoader());
			this.knowsScripts = knowsScripts;
		}

		@Override
		protected Class<?> findClass(String name) throws ClassNotFoundException {
			String file = name.replace('.', '/');
			try (InputStream found = getResourceAsStream(file + ".class")) {
				if (found == null) throw new ClassNotFoundException(name);
				byte[] code = found.readAllBytes();
				byte[] changed = knowsScripts ? new EditorImports.Change().transform(this, file, null, null, code) : null;
				if (changed != null) code = changed;
				return defineClass(name, code, 0, code.length);
			} catch (IOException e) {
				throw new ClassNotFoundException(name, e);
			}
		}
	}

	@TempDir
	private Path folder;

	/** @return what it doesn't like */
	private String compile(boolean knowsScripts, Map<String, String> files) throws Exception {
		List<String> args = new ArrayList<>(List.of("-25", "-warn:unusedImport", "-proc:none", "-encoding", "UTF-8", "-d", "none", "-cp",
				TestClasspath.paths().stream().map(Path::toString).collect(Collectors.joining(System.getProperty("path.separator")))));
		for (Map.Entry<String, String> file : files.entrySet()) {
			Path path = folder.resolve(file.getKey() + ".java");
			Files.createDirectories(path.getParent());
			Files.writeString(path, file.getValue());
			args.add(path.toString());
		}
		StringWriter problems = new StringWriter();
		try (Compiler compiler = new Compiler(knowsScripts); PrintWriter out = new PrintWriter(problems)) {
			Object main = compiler.loadClass(MAIN).getConstructor(PrintWriter.class, PrintWriter.class, boolean.class).newInstance(out, out, false);
			main.getClass().getMethod("compile", String[].class).invoke(main, (Object) args.toArray(String[]::new));
		}
		return problems.toString();
	}

	private void works(String... namesAndTexts) throws Exception {
		Map<String, String> files = new LinkedHashMap<>();
		for (int i = 0; i < namesAndTexts.length; i += 2) files.put(namesAndTexts[i], namesAndTexts[i + 1]);
		assertEquals("", compile(true, files));
	}

	private static final String WELCOME = """
			public class Welcome extends Script {
				private final Map<UUID, Vector> speeds = new HashMap<>();
				private final Consumer<Player> greet = player -> send(player, "<green>Hi");

				@Override
				public void load() {
					on(PlayerJoinEvent.class, event -> greet.accept(event.getPlayer()));
					BossBar bar = BossBar.bossBar(Component.text("Hi"), 1, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
					List<ItemStack> items = List.of(ItemStack.of(Material.DIAMOND));
				}
			}
			""";

	@Test
	void scriptsNeedNoImports() throws Exception {
		works("Welcome", WELCOME);
	}

	@Test
	void withoutUsTheyDo() throws Exception {
		assertTrue(compile(false, Map.of("Welcome", WELCOME)).contains("Script cannot be resolved to a type"));
	}

	@Test
	void theirOwnImportsStillCount() throws Exception {
		works("Lists", """
				import java.util.Vector;
				import org.bukkit.*;
				import static java.lang.Math.max;

				public class Lists extends Script {
					Vector<String> names = new Vector<>();
					World world;
					Player first;
					int most = max(1, 2);

					@Override
					public void load() {}
				}
				""");
	}

	@Test
	void theirOwnClassesWin() throws Exception {
		works("Own", """
				public class Own extends Script {
					int size = new Vector().own;
					int width = new Inner.Consumer().own;

					static class Inner {
						static class Consumer {
							int own;
						}
					}

					@Override
					public void load() {}
				}

				class Vector {
					int own;
				}
				""");
	}

	@Test
	void sharedClassesWin() throws Exception {
		works("shared/Vector", """
				public class Vector {
					public int own;
				}
				""", "scripts/Uses", """
				public class Uses extends Script {
					int size = new Vector().own;

					@Override
					public void load() {}
				}
				""");
	}

	@Test
	void otherClassesHaveWhatScriptsInherit() throws Exception {
		works("Texts", """
				class Texts {
					static final long SOON = seconds(3);
					static final int FIRST = vars.getInt("first");

					static void greet(Player player) {
						send(player, "<green>Hi");
					}
				}
				""");
	}

	@Test
	void aFileWithAPackageBringsItsOwn() throws Exception {
		assertTrue(compile(true, Map.of("games/Arena", "package games;\nclass Arena { Player owner; }\n")).contains("Player cannot be resolved to a type"));
	}

	/** The - turns a script off. It isn't part of the name. */
	@Test
	void disabledScriptsHaveTheRightName() throws Exception {
		works("-Welcome", WELCOME, "-old/--Off", "public class Off extends Script {\n\t@Override\n\tpublic void load() {}\n}\n");
	}

	@Test
	void mistakesAreStillMistakes() throws Exception {
		String problems = compile(true, Map.of("Wrong", "public class Wrong extends Script {\n\tPlayr first;\n}\n"));
		assertTrue(problems.contains("Playr cannot be resolved to a type"), problems);
		problems = compile(true, Map.of("One", "public class Two {}\n"));
		assertTrue(problems.contains("The public type Two must be defined in its own file"), problems);
	}

	@Test
	void theExamplesOfTheDocsHaveNoErrors() throws Exception {
		Map<String, String> files = new LinkedHashMap<>(Examples.shared());
		files.putAll(Examples.all());
		assertEquals("", compile(true, files));
	}
}
