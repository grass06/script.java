package dev.scriptjava;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.command.CommandSender;

/**
 * Makes the folder of script.java a project for IntelliJ IDEA, VS Code and others, so that they know what scripts can use. All that
 * someone changed in these files stays.
 */
final class IdeProject {
	private static final String BUILD = "build.gradle";
	private static final List<String> FILES = List.of(BUILD, "settings.gradle", "gradle/wrapper/gradle-wrapper.properties");
	private static final String HINT = "# /script project writes the lines below. Use it again after updates, and when there are new libraries in config.yml.";

	private final Path folder;
	private final Platform platform;
	private final Settings settings;

	IdeProject(Path folder, Platform platform, Settings settings) {
		this.folder = folder;
		this.platform = platform;
		this.settings = settings;
	}

	void run(CommandSender sender) {
		boolean isOwnBuild;
		try {
			for (String name : FILES) {
				Path file = folder.resolve(name);
				if (Files.exists(file)) continue;
				Files.createDirectories(file.getParent());
				Files.writeString(file, original(name));
			}
			isOwnBuild = !Files.readString(folder.resolve(BUILD)).replace("\r", "").equals(original(BUILD));
			writeVersions();
		} catch (IOException e) {
			send(sender, NamedTextColor.RED, "Can't write the files in plugins/script.java (" + e.getMessage() + ").");
			return;
		}
		if (isOwnBuild) {
			send(sender, NamedTextColor.YELLOW, "There's a build.gradle already, and it stays as it is. For the one of script.java, delete it and use /script project again.");
		}
		send(sender, NamedTextColor.GREEN, "plugins/script.java is a project now. Open that folder in IntelliJ IDEA or VS Code, and it shows you what you can type.");
		send(sender, NamedTextColor.GRAY, "Is the server on another computer? Then copy the folder to yours first.");
	}

	private static String original(String name) throws IOException {
		try (InputStream file = IdeProject.class.getResourceAsStream("/project/" + name)) {
			return new String(file.readAllBytes(), StandardCharsets.UTF_8).replace("\r", "");
		}
	}

	/** The only thing that changes later. Other lines in there stay. */
	private void writeVersions() throws IOException {
		Path file = folder.resolve("gradle.properties");
		List<String> lines = new ArrayList<>(Files.exists(file) ? Files.readAllLines(file) : List.of(HINT));
		// "26.4.1.build.91-beta" is only there for Paper itself, and not for other servers like it.
		set(lines, "paper", platform.apiVersion().replaceFirst("(\\.build\\.|-).*", "") + ".build.+");
		set(lines, "scriptjava", platform.ownVersion());
		set(lines, "libraries", String.join(",", settings.libraries()));
		Files.writeString(file, String.join("\n", lines) + "\n");
	}

	private static void set(List<String> lines, String name, String value) {
		String line = name + "=" + value;
		for (int i = 0; i < lines.size(); i++) {
			if (!lines.get(i).startsWith(name + "=")) continue;
			lines.set(i, line);
			return;
		}
		lines.add(line);
	}

	private static void send(CommandSender sender, TextColor color, String text) {
		sender.sendMessage(Component.text(text, color));
	}
}
