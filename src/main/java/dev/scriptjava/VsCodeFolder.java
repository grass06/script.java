package dev.scriptjava;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import dev.scriptjava.SourceFolder.Stamp;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.module.ModuleDescriptor.Version;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The folder "vscode" of the server: VS Code, its extension for Java, its settings, and what it remembers. It can't be in the folder of
 * script.java, because VS Code then takes its own files for a part of the scripts. When it's deleted, the next start makes a new one.
 */
final class VsCodeFolder {
	/** @param sha256 only this file was tested, so no other one is used */
	record Download(String address, long bytes, String sha256) {}

	/**
	 * Where everything comes from.
	 *
	 * @param code VS Code, for each kind of processor
	 * @param java its extension for Java
	 * @param paper the code of Paper's API, because the explanations are in there. {@code <version>} is its version
	 * @param own the same for script.java
	 */
	record Downloads(Map<String, Download> code, Download java, String paper, String own) {}

	private interface Unpacking {
		void unpack(Path file, Path into) throws IOException, InterruptedException;
	}

	private static final String CODE = "4.151.0";
	private static final String JAVA = "1.59.0";
	private static final String CODE_ADDRESS = "https://github.com/coder/code-server/releases/download/v" + CODE + "/code-server-" + CODE + "-linux-";

	static final Downloads DOWNLOADS = new Downloads(Map.of(
			"amd64", new Download(CODE_ADDRESS + "amd64.tar.gz", 223_948_752, "91df6a8166151ff511b353a9e6b55eb07ac510c72f22d1ec2b6283e97a3bdd1a"),
			"aarch64", new Download(CODE_ADDRESS + "arm64.tar.gz", 224_300_164, "c63a93feaf4f902ca3af7a0ce784777d0a0abbcfcf29376a722406696b75b4ef")),
			new Download("https://open-vsx.org/api/redhat/java/" + JAVA + "/file/redhat.java-" + JAVA + ".vsix", 53_543_222,
					"70d97083eb4a2fe9fd17fa8b70fe242fd86b60a88d0da2a9b3501526d9c05271"),
			"https://repo.papermc.io/repository/maven-public/io/papermc/paper/paper-api/<version>/paper-api-<version>-sources.jar",
			"https://github.com/grass06/script.java/releases/download/v<version>/script.java-<version>-sources.jar");

	private static final Duration LOST = Duration.ofMinutes(10);
	/** While it unpacks, the packed file is there too. */
	private static final long NEEDED_SPACE = 1_000_000_000;
	private static final Pattern JAVA_FOLDER = Pattern.compile("redhat\\.java-([\\d.]+\\d).*");
	private static final Pattern PAPER_JAR = Pattern.compile("paper-api-(.+)\\.jar");
	private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);
	/** These are for the server, and VS Code would listen to them too. */
	private static final Pattern NOT_FOR_IT = Pattern.compile("PORT|HASHED_PASSWORD|NODE_OPTIONS|(CODE_SERVER|VSCODE|XDG)_.*|JAVA_TOOL_OPTIONS|_JAVA_OPTIONS|JDK_JAVA_OPTIONS");
	/** The first one tells it which imports scripts have. Scripts are small, so it doesn't need much memory. */
	private static final String JAVA_OPTIONS = "-javaagent:\"<own jar>\" -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xms64m -Xmx512m";
	/** When the memory is full, VS Code goes off and not Minecraft. When both have a lot to do, Minecraft goes first. */
	private static final String LESS_IMPORTANT = "echo 1000 > /proc/self/oom_score_adj; exec nice -n 10 \"$@\"";
	private static final List<String> CODE_FOLDERS = List.of("scripts", "shared");
	private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	/** Where the packages of a file start, as long as it's saved like this. */
	private record Start(Stamp saved, String folder) {}

	private final Path server;
	private final Path scripts;
	private final Path ownJar;
	private final Supplier<List<Path>> jars;
	private final String ownVersion;
	private final String system;
	private final String processor;
	private final Downloads downloads;
	private final Path folder;
	private final Path code;
	private final Path extensions;
	private final Path explanations;
	private final Path workspace;
	/** From a jar to the one with its code. */
	private final Map<String, String> explained = new TreeMap<>();
	private final Map<Path, Start> starts = new HashMap<>();
	private String writtenSettings;
	private Set<String> writtenFolders;

	/**
	 * @param server the folder that it's in
	 * @param scripts the folder of script.java, which VS Code shows
	 * @param jars what scripts can use
	 * @param system what Java calls it, like "Linux" and "amd64"
	 */
	VsCodeFolder(Path server, Path scripts, Path ownJar, Supplier<List<Path>> jars, String ownVersion, String system, String processor, Downloads downloads) {
		this.server = server;
		this.scripts = scripts;
		this.ownJar = ownJar;
		this.jars = jars;
		this.ownVersion = ownVersion;
		this.system = system;
		this.processor = processor;
		this.downloads = downloads;
		folder = server.resolve("vscode");
		code = folder.resolve("code-" + CODE);
		extensions = folder.resolve("extensions");
		explanations = folder.resolve("explanations");
		workspace = folder.resolve("script.java.code-workspace");
	}

	/** Why it can't run on this computer, or null. */
	String problem() {
		if (system.equals("Linux") && downloads.code.containsKey(processor)) return null;
		return "VS Code on a web page needs a server with Linux on a usual processor, and this one has " + system + " (" + processor + ")."
				+ " Use /script project instead. Then IntelliJ IDEA or VS Code on your own computer can open the scripts.";
	}

	/** What VS Code says while it runs. */
	Path log() {
		return folder.resolve("log.txt");
	}

	/** For its web page. */
	Certificate certificate() {
		return Certificate.in(folder);
	}

	/** The programs from here that run. When the server crashed, the ones from before still do. */
	List<ProcessHandle> programs() throws IOException {
		if (Files.notExists(folder)) return List.of();
		Path real = folder.toRealPath();
		return ProcessHandle.allProcesses().filter(program -> program.info().command().filter(command -> Path.of(command).startsWith(real)).isPresent()).toList();
	}

	/** How to start it. */
	ProcessBuilder program(int port, String password) {
		Certificate certificate = certificate();
		ProcessBuilder program = new ProcessBuilder("sh", "-c", LESS_IMPORTANT, "sh", code.resolve("bin/code-server").toString(),
				"--config", folder.resolve("config.yaml").toString(),
				"--bind-addr", "0.0.0.0:" + port,
				"--cert", certificate.file().toString(), "--cert-key", certificate.key().toString(),
				"--auth", "password",
				"--user-data-dir", folder.resolve("data").toString(),
				"--extensions-dir", extensions.toString(),
				"--i18n", folder.resolve("login.json").toString(),
				"--app-name", "script.java",
				"--idle-timeout-seconds", String.valueOf(VsCode.ALONE.toSeconds()),
				// After this, a page that lost its connection has to load again. Until then it keeps a lot of memory.
				"--reconnection-grace-time", String.valueOf(LOST.toSeconds()),
				"--disable-telemetry", "--disable-update-check", "--disable-workspace-trust", "--disable-getting-started-override", "--disable-proxy",
				// Otherwise each browser remembers for itself what's open.
				"--enable-remote-storage",
				// The link always opens the scripts.
				"--ignore-last-opened",
				workspace.toString());
		Map<String, String> environment = program.environment();
		environment.keySet().removeIf(name -> NOT_FOR_IT.matcher(name).matches());
		environment.put("PASSWORD", password);
		// It writes files there too, and they belong in this folder.
		environment.put("HOME", folder.resolve("home").toString());
		return program.directory(server.toFile()).redirectErrorStream(true).redirectOutput(log().toFile());
	}

	/**
	 * Gets what isn't there yet, and writes the settings. The first time it can take minutes.
	 *
	 * @param tell gets how far it is
	 * @throws IllegalStateException when it can't work, and why
	 */
	void prepare(Consumer<String> tell) throws IOException, InterruptedException {
		Files.createDirectories(folder);
		Download newCode = Files.exists(code) ? null : downloads.code.get(processor);
		Download newJava = hasJava() ? null : downloads.java;
		long bytes = (newCode == null ? 0 : newCode.bytes) + (newJava == null ? 0 : newJava.bytes);
		if (bytes > 0) {
			long space = Files.getFileStore(folder).getUsableSpace();
			if (space < NEEDED_SPACE) throw new IllegalStateException("it needs 1 GB on the disk, and only " + space / 1_000_000 + " MB are left.");
			tell.accept("VS Code isn't on this server yet, so it gets downloaded. That's " + bytes / 1_000_000 + " MB.");
			Progress progress = new Progress(bytes, tell);
			if (newCode != null) get(newCode, progress, VsCodeFolder::unpackCode, code, "code-");
			if (newJava != null) {
				get(newJava, progress, VsCodeFolder::unpackExtension, extensions.resolve("redhat.java-" + JAVA + "-universal"), "redhat.java-");
				// A list of all extensions. VS Code makes a new one when it isn't there.
				Files.deleteIfExists(extensions.resolve("extensions.json"));
			}
		}
		getExplanations();
		certificate().prepare();
		copy("config.yaml", folder);
		copy("login.json", folder);
		Path own = folder.resolve("data/User");
		if (Files.notExists(own.resolve("settings.json"))) copy("settings.json", own);
		copy("script.java.code-snippets", own.resolve("snippets"));
		writtenSettings = null;
		writtenFolders = null;
		writeSettings();
	}

	/** Tells how far it is after each quarter. */
	private static final class Progress implements LongConsumer {
		private final long all;
		private final Consumer<String> tell;
		private long done;
		private long quarters;

		Progress(long all, Consumer<String> tell) {
			this.all = all;
			this.tell = tell;
		}

		@Override
		public void accept(long bytes) {
			long now = 4 * (done + bytes) / all;
			if (now <= quarters || now > 3) return;
			quarters = now;
			tell.accept("VS Code: " + 25 * now + "%");
		}
	}

	/** Someone can have a newer one, because VS Code has a button for that. */
	private boolean hasJava() throws IOException {
		if (Files.notExists(extensions)) return false;
		try (Stream<Path> all = Files.list(extensions)) {
			return all.map(each -> JAVA_FOLDER.matcher(each.getFileName().toString()))
					.anyMatch(name -> name.matches() && Version.parse(name.group(1)).compareTo(Version.parse(JAVA)) >= 0);
		}
	}

	/** @param start the names of the older ones start with it too, and those go */
	private void get(Download download, Progress progress, Unpacking unpacking, Path target, String start) throws IOException, InterruptedException {
		Path file = folder.resolve("download");
		Path unpacked = folder.resolve("unpacked");
		URI address = URI.create(download.address);
		try {
			progress.accept(0);
			Web.file(Web.to(address).build(), file, progress);
			if (!sha256(file).equals(download.sha256)) throw new IllegalStateException("what " + address.getHost() + " sent isn't the right file.");
			Worlds.deleteFiles(unpacked);
			Files.createDirectories(unpacked);
			unpacking.unpack(file, unpacked);
			Files.createDirectories(target.getParent());
			deleteAll(target.getParent(), start);
			Files.move(unpacked, target);
			progress.done += download.bytes;
		} finally {
			Files.deleteIfExists(file);
			Worlds.deleteFiles(unpacked);
		}
	}

	private static String sha256(Path file) throws IOException {
		try (DigestInputStream content = new DigestInputStream(Files.newInputStream(file), MessageDigest.getInstance("SHA-256"))) {
			content.transferTo(OutputStream.nullOutputStream());
			return HexFormat.of().formatHex(content.getMessageDigest().digest());
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void deleteAll(Path folder, String start) throws IOException {
		List<Path> old;
		try (Stream<Path> all = Files.list(folder)) {
			old = all.filter(each -> each.getFileName().toString().startsWith(start)).toList();
		}
		for (Path each : old) Worlds.deleteFiles(each);
	}

	/** Without the helpers for AI, which are almost half of it. */
	private static void unpackCode(Path file, Path into) throws IOException, InterruptedException {
		run(new ProcessBuilder("tar", "-xzf", file.toString(), "-C", into.toString(), "--strip-components=1", "--no-same-owner",
				"--exclude=*/@microsoft/copilot-sdk-*", "--exclude=*/extensions/copilot"), "it can't be unpacked");
	}

	/**
	 * Waits until a program is done.
	 *
	 * @param problem for when it doesn't work
	 */
	static void run(ProcessBuilder program, String problem) throws IOException, InterruptedException {
		program.environment().keySet().removeIf(name -> NOT_FOR_IT.matcher(name).matches());
		Process running = program.redirectErrorStream(true).start();
		try {
			String said = new String(running.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
			if (running.waitFor() != 0) throw new IllegalStateException(problem + " (" + said + ").");
		} finally {
			running.destroy();
		}
	}

	private static void unpackExtension(Path file, Path into) throws IOException {
		String start = "extension/";
		try (ZipFile zip = new ZipFile(file.toFile())) {
			for (ZipEntry entry : Collections.list(zip.entries())) {
				if (entry.isDirectory() || !entry.getName().startsWith(start)) continue;
				Path path = into.resolve(entry.getName().substring(start.length()));
				Files.createDirectories(path.getParent());
				try (InputStream content = zip.getInputStream(entry)) {
					Files.copy(content, path);
				}
			}
		}
	}

	/** They show when the mouse is on something. Everything else works without them. */
	private void getExplanations() throws InterruptedException {
		explained.clear();
		for (Path jar : jars.get()) {
			Matcher paper = PAPER_JAR.matcher(jar.getFileName().toString());
			if (paper.matches()) getExplanation(jar, "paper-api-", paper.group(1), downloads.paper);
		}
		getExplanation(ownJar, "script.java-", ownVersion, downloads.own);
	}

	private void getExplanation(Path jar, String name, String version, String address) throws InterruptedException {
		Path file = explanations.resolve(name + version + "-sources.jar");
		try {
			if (Files.notExists(file)) {
				byte[] content = Web.bytes(Web.to(URI.create(address.replace("<version>", version))).build());
				Files.createDirectories(explanations);
				deleteAll(explanations, name);
				Files.write(file, content);
			}
			explained.put(jar.toString(), file.toString());
		} catch (IOException | WebException e) {
			// Then there are none. It's like that for a version that isn't released.
		}
	}

	private static void copy(String name, Path into) throws IOException {
		Files.createDirectories(into);
		try (InputStream file = VsCodeFolder.class.getResourceAsStream("/vscode/" + name)) {
			Files.copy(file, into.resolve(name), StandardCopyOption.REPLACE_EXISTING);
		}
	}

	/** Tells VS Code how everything is now. While it runs, it notices by itself when this changes. */
	void writeSettings() throws IOException {
		Map<String, Object> settings = new LinkedHashMap<>();
		settings.put("java.jdt.ls.java.home", System.getProperty("java.home"));
		settings.put("java.jdt.ls.vmargs", JAVA_OPTIONS.replace("<own jar>", ownJar.toString()));
		settings.put("java.jdt.ls.lombokSupport.enabled", false);
		settings.put("java.configuration.updateBuildConfiguration", "automatic");
		// What /script project makes is for other computers.
		settings.put("java.import.gradle.enabled", false);
		settings.put("java.import.maven.enabled", false);
		settings.put("java.project.referencedLibraries", new TreeMap<>(Map.of("include", jars.get().stream().map(Path::toString).toList(), "sources", explained)));
		String now = JSON.toJson(settings);
		if (!now.equals(writtenSettings)) {
			Path file = folder.resolve("data/Machine/settings.json");
			Files.createDirectories(file.getParent());
			Files.writeString(file, now);
			writtenSettings = now;
		}
		Set<String> codeFolders = codeFolders();
		if (codeFolders.equals(writtenFolders)) return;
		writeWorkspace(codeFolders);
		writtenFolders = codeFolders;
	}

	/** The part that knows Java only looks in here for these folders. Someone can have other settings and folders in it, and they stay. */
	private void writeWorkspace(Set<String> codeFolders) throws IOException {
		JsonObject all = null;
		JsonObject settings = null;
		try {
			all = Files.exists(workspace) ? JSON.fromJson(Files.readString(workspace), JsonObject.class) : null;
			settings = all == null ? null : all.getAsJsonObject("settings");
		} catch (JsonParseException | ClassCastException e) {
			// Then it's a new one.
			all = null;
		}
		if (all == null || !all.has("folders")) {
			JsonObject shown = new JsonObject();
			shown.addProperty("path", folder.relativize(scripts).toString().replace('\\', '/'));
			shown.addProperty("name", "script.java");
			all = new JsonObject();
			all.add("folders", JSON.toJsonTree(List.of(shown)));
		}
		if (settings == null) settings = new JsonObject();
		settings.add("java.project.sourcePaths", JSON.toJsonTree(codeFolders));
		all.add("settings", settings);
		Files.writeString(workspace, JSON.toJson(all));
	}

	/** Where packages start. A file in a folder is only in a package when it says so, and VS Code doesn't know that. */
	private Set<String> codeFolders() throws IOException {
		Set<String> found = new TreeSet<>(CODE_FOLDERS);
		for (String each : CODE_FOLDERS) {
			if (Files.exists(scripts.resolve(each))) addCodeFolders(scripts.resolve(each), found);
		}
		return found;
	}

	/** @return whether there's code in it */
	private boolean addCodeFolders(Path in, Set<String> found) throws IOException {
		List<Path> inside;
		try (Stream<Path> all = Files.list(in)) {
			// Neither disabled nor hidden.
			inside = all.filter(each -> !each.getFileName().toString().matches("[-.].*")).toList();
		}
		boolean hasCode = false;
		for (Path each : inside) {
			if (Files.isDirectory(each)) {
				hasCode |= addCodeFolders(each, found);
			} else if (each.toString().endsWith(ScriptFile.EXTENSION)) {
				hasCode = true;
				found.add(start(each));
			}
		}
		// So that VS Code doesn't write a package into the first file that someone makes there.
		if (!hasCode) found.add(name(in));
		return hasCode;
	}

	/** The folder that a file is in, without the ones for its package. */
	private String start(Path file) throws IOException {
		Stamp now = SourceFolder.stamp(file);
		Start known = starts.get(file);
		if (known != null && known.saved.equals(now)) return known.folder;
		String in = name(file.getParent());
		Matcher line = PACKAGE.matcher(Files.readString(file));
		String end = line.find() ? "/" + line.group(1).replace('.', '/') : "";
		String start = in.endsWith(end) ? in.substring(0, in.length() - end.length()) : in;
		starts.put(file, new Start(now, start));
		return start;
	}

	private String name(Path codeFolder) {
		return scripts.relativize(codeFolder).toString().replace('\\', '/');
	}
}
