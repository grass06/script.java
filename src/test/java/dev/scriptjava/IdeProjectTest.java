package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The files for IntelliJ IDEA and VS Code. */
class IdeProjectTest {
	private static final String HINT = "# /script project writes the lines below. Use it again after updates, and when there are new libraries in config.yml.";
	private static final List<String> DONE = List.of(
			"plugins/script.java is a project now. Open that folder in IntelliJ IDEA or VS Code, and it shows you what you can type.",
			"Is the server on another computer? Then copy the folder to yours first.");

	@TempDir
	private Path folder;
	private final FakePlatform platform = new FakePlatform();
	private final FakeSender steve = FakeSender.player("Steve");
	private final YamlConfiguration config = new YamlConfiguration();
	private final Settings settings = new Settings(() -> config);
	private IdeProject project;

	@BeforeEach
	void setUp() {
		settings.read();
		project = new IdeProject(folder, platform, settings);
	}

	private String text(String file) throws IOException {
		return Files.readString(folder.resolve(file));
	}

	@Test
	void theFilesAreThere() throws IOException {
		project.run(steve.sender());
		assertEquals(DONE, steve.messages());
		assertTrue(text("build.gradle").contains("srcDirs = ['scripts', 'shared']"), text("build.gradle"));
		assertTrue(text("settings.gradle").contains("rootProject.name"), text("settings.gradle"));
		assertTrue(text("gradle/wrapper/gradle-wrapper.properties").contains("distributionUrl="));
		// The newest API for this version of Minecraft. Other servers than Paper have their own numbers.
		assertEquals(HINT + "\npaper=26.4.1.build.+\nscriptjava=1.5.0\nlibraries=\n", text("gradle.properties"));
	}

	@Test
	void librariesAreInThere() throws IOException {
		config.set("libraries", List.of("net.objecthunter:exp4j:0.4.8", "com.example:other:1.0"));
		settings.read();
		project.run(steve.sender());
		assertTrue(text("gradle.properties").endsWith("\nlibraries=net.objecthunter:exp4j:0.4.8,com.example:other:1.0\n"), text("gradle.properties"));
	}

	@Test
	void theSecondTimeItOnlyChangesVersions() throws IOException {
		project.run(steve.sender());
		String build = text("build.gradle");
		Files.writeString(folder.resolve("gradle.properties"), "org.gradle.jvmargs=-Xmx2g\n" + text("gradle.properties").replace("1.5.0", "1.4.0") + "# my own\n");
		steve.received.clear();
		platform.apiVersion = "26.5.build.3-alpha";
		project.run(steve.sender());
		assertEquals(DONE, steve.messages());
		assertEquals("org.gradle.jvmargs=-Xmx2g\n" + HINT + "\npaper=26.5.build.+\nscriptjava=1.5.0\nlibraries=\n# my own\n", text("gradle.properties"));
		assertEquals(build, text("build.gradle"));
	}

	@Test
	void ownFilesStay() throws IOException {
		Files.writeString(folder.resolve("build.gradle"), "plugins { id 'java' }\n");
		Files.writeString(folder.resolve("settings.gradle"), "rootProject.name = 'mine'\n");
		project.run(steve.sender());
		assertEquals("plugins { id 'java' }\n", text("build.gradle"));
		assertEquals("rootProject.name = 'mine'\n", text("settings.gradle"));
		assertEquals(List.of("There's a build.gradle already, and it stays as it is. For the one of script.java, delete it and use /script project again.",
				DONE.getFirst(), DONE.getLast()), steve.messages());
	}

	@Test
	void whenItCantWrite() throws IOException {
		Files.createDirectory(folder.resolve("gradle.properties"));
		project.run(steve.sender());
		assertEquals(1, steve.messages().size());
		assertTrue(steve.messages().getFirst().startsWith("Can't write the files in plugins/script.java ("), steve.messages().getFirst());
	}
}
