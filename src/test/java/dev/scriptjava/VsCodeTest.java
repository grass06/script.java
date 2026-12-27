package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.scriptjava.TestWebsite.Answer;
import dev.scriptjava.TestWebsite.Page;
import dev.scriptjava.VsCodeFolder.Download;
import dev.scriptjava.VsCodeFolder.Downloads;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** /script vscode. The real one only runs on Linux, so another program is on its port here. */
class VsCodeTest {
	private static final long GIGABYTE = 1_000_000_000;

	@TempDir
	private Path server;
	@TempDir
	private Path packed;
	private final FakePlatform platform = new FakePlatform();
	private final FakeSender steve = FakeSender.player("Steve");
	private final YamlConfiguration config = new YamlConfiguration();
	private final Settings settings = new Settings(() -> config);
	private final List<Path> jars = new CopyOnWriteArrayList<>();
	private final List<ProcessBuilder> started = new CopyOnWriteArrayList<>();
	private TestWebsite website;
	private Path scripts;
	private Path ownJar;
	private Downloads downloads;
	private VsCodeFolder folder;
	private VsCode vscode;
	private int port;
	private long freeMemory = 2 * GIGABYTE;
	private boolean isBroken;

	@BeforeEach
	void setUp() throws Exception {
		scripts = Files.createDirectories(server.resolve("plugins/script.java"));
		ownJar = server.resolve("plugins/script.java-1.5.0.jar");
		write("plugins/script.java/scripts/Hello.java", "public class Hello extends Script {}");
		Files.createDirectories(scripts.resolve("shared"));
		jars.addAll(List.of(server.resolve("libraries/paper-api-26.4.1.build.91-beta.jar"), ownJar));
		steve.joined = InetSocketAddress.createUnresolved("play.example.com", 25565);
		try (ServerSocket free = new ServerSocket(0)) {
			port = free.getLocalPort();
		}
		config.set("vscode-port", port);
		settings.read();
		website = new TestWebsite();
		downloads = new Downloads(Map.of("amd64", download("/code.tar.gz", code(), 223_948_752)), download("/java.vsix", extension(), 53_543_222),
				website.address("/paper/<version>"), website.address("/own/<version>"));
		website.page("/paper/26.4.1.build.91-beta", "what Paper says");
		website.page("/address", "198.51.100.4\n");
		vscode = on("Linux", "amd64");
	}

	@AfterEach
	void close() {
		vscode.close();
		website.close();
	}

	private VsCodeFolder folder(String system, String processor) {
		return new VsCodeFolder(server, scripts, ownJar, () -> jars, "1.5.0", system, processor, downloads);
	}

	private VsCode on(String system, String processor) {
		folder = folder(system, processor);
		return new VsCode(folder, platform, settings, () -> freeMemory, this::start, new ServerAddress(this::find, website.address("/address")));
	}

	/** What the internet says about a name. */
	private InetAddress[] find(String name) throws UnknownHostException {
		assertTrue(Thread.currentThread().isVirtual(), "The server would wait for it");
		return switch (name) {
			case "play.example.com" -> new InetAddress[]{InetAddress.getByName("2001:db8::7"), InetAddress.getByName("203.0.113.7")};
			case "node5.example.com" -> new InetAddress[]{InetAddress.getByName("203.0.113.5")};
			case "only6.example.com" -> new InetAddress[]{InetAddress.getByName("2001:db8::6")};
			case "inside.example.com" -> new InetAddress[]{InetAddress.getByName("172.18.0.1")};
			case "localhost", "192.168.1.5" -> InetAddress.getAllByName(name);
			default -> throw new UnknownHostException(name);
		};
	}

	private Process start(ProcessBuilder program) throws IOException {
		started.add(program);
		String classes = Path.of(URI.create(FakeVsCode.class.getProtectionDomain().getCodeSource().getLocation().toString())).toString();
		return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-XX:TieredStopAtLevel=1", "-cp", classes,
				FakeVsCode.class.getName(), isBroken ? "broken" : String.valueOf(port)).redirectErrorStream(true).redirectOutput(program.redirectOutput()).start();
	}

	private Path write(String name, String text) throws IOException {
		Path file = server.resolve(name);
		Files.createDirectories(file.getParent());
		return Files.writeString(file, text);
	}

	private Download download(String path, byte[] content, long bytes) throws Exception {
		website.page(path, content);
		return new Download(website.address(path), bytes, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)));
	}

	private byte[] code() throws Exception {
		for (String file : List.of("bin/code-server", "node_modules/@microsoft/copilot-sdk/index.js", "node_modules/@microsoft/copilot-sdk-linux-x64/copilot",
				"lib/vscode/extensions/copilot/dist/extension.js", "lib/vscode/extensions/java/package.json")) {
			Path path = packed.resolve("code-server-4.151.0-linux-amd64").resolve(file);
			Files.createDirectories(path.getParent());
			Files.writeString(path, file);
		}
		Process tar = new ProcessBuilder("tar", "-czf", "code.tar.gz", "code-server-4.151.0-linux-amd64").directory(packed.toFile()).inheritIO().start();
		assertEquals(0, tar.waitFor());
		return Files.readAllBytes(packed.resolve("code.tar.gz"));
	}

	private static byte[] extension() throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
			for (String file : List.of("extension.vsixmanifest", "extension/package.json", "extension/server/plugins/jdt.jar")) {
				ZipEntry entry = new ZipEntry(file);
				// Otherwise it's another file each time.
				entry.setTime(0);
				zip.putNextEntry(entry);
				zip.write(file.getBytes());
			}
		}
		return bytes.toByteArray();
	}

	private void use(String typed) {
		vscode.run(typed, steve.sender());
	}

	private void tickUntil(BooleanSupplier isThere) throws InterruptedException {
		for (int i = 0; i < 6000 && !isThere.getAsBoolean(); i++) {
			Thread.sleep(5);
			platform.tick(1);
		}
		assertTrue(isThere.getAsBoolean(), steve.messages() + " " + platform.logged());
	}

	/** Until Steve gets the message that starts like this. */
	private void tickUntil(String message) throws InterruptedException {
		tickUntil(() -> steve.messages().stream().anyMatch(each -> each.startsWith(message)));
	}

	private void open() throws InterruptedException {
		use("");
		tickUntil("Only for you");
	}

	private String link() {
		return steve.received.stream().map(Component::clickEvent).filter(click -> click != null && click.action() == ClickEvent.Action.OPEN_URL)
				.map(click -> ((ClickEvent.Payload.Text) click.payload()).value()).reduce((_, last) -> last).orElseThrow();
	}

	/** The files in the folder of VS Code, without the ones of the running program. */
	private List<String> files() throws IOException {
		Path folder = server.resolve("vscode");
		if (Files.notExists(folder)) return List.of();
		try (Stream<Path> files = Files.walk(folder)) {
			return files.filter(Files::isRegularFile).map(file -> folder.relativize(file).toString().replace('\\', '/')).sorted().toList();
		}
	}

	private JsonObject serverSettings() throws IOException {
		return JsonParser.parseString(Files.readString(server.resolve("vscode/data/Machine/settings.json"))).getAsJsonObject();
	}

	private JsonObject workspace() throws IOException {
		return JsonParser.parseString(Files.readString(server.resolve("vscode/script.java.code-workspace"))).getAsJsonObject();
	}

	private List<String> sources() throws IOException {
		return texts(workspace().getAsJsonObject("settings").getAsJsonArray("java.project.sourcePaths"));
	}

	private static List<String> texts(JsonArray array) {
		return StreamSupport.stream(array.spliterator(), false).map(JsonElement::getAsString).toList();
	}

	private boolean isOpen() {
		try (Socket _ = new Socket(InetAddress.getLoopbackAddress(), port)) {
			return true;
		} catch (IOException e) {
			return false;
		}
	}

	private X509Certificate certificate() throws Exception {
		try (InputStream file = Files.newInputStream(server.resolve("vscode/certificate.pem"))) {
			return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(file);
		}
	}

	/** For how many days it still works. */
	private long days() throws Exception {
		return Duration.between(Instant.now(), certificate().getNotAfter().toInstant()).toDays();
	}

	@Test
	void theFirstTimeItGetsEverything() throws Exception {
		open();
		assertEquals(List.of("VS Code isn't on this server yet, so it gets downloaded. That's 277 MB.",
				"VS Code: 75%",
				"VS Code starts...",
				"Click here to open VS Code.",
				"Your browser warns you first, because your server made the certificate for https itself. Click on Advanced there, and then on"
						+ " Continue or Proceed.",
				"Only for you: with this link, anyone can change your scripts. When the page doesn't open, your host has to open the port " + port
						+ ", or set vscode-port in config.yml to one that's open."), steve.messages());
		assertTrue(link().matches("https://203\\.0\\.113\\.7:" + port + "/login#[A-Za-z0-9]{24}"), link());
		assertTrue(isOpen());
		assertEquals(List.of("certificate.pem",
				"code-4.151.0/bin/code-server",
				"code-4.151.0/lib/vscode/extensions/java/package.json",
				"code-4.151.0/node_modules/@microsoft/copilot-sdk/index.js",
				"config.yaml",
				"data/Machine/settings.json",
				"data/User/settings.json",
				"data/User/snippets/script.java.code-snippets",
				"explanations/paper-api-26.4.1.build.91-beta-sources.jar",
				"extensions/redhat.java-1.59.0-universal/package.json",
				"extensions/redhat.java-1.59.0-universal/server/plugins/jdt.jar",
				"key.pem",
				"log.txt",
				"login.json",
				"script.java.code-workspace"), files());
	}

	@Test
	void theSecondTimeItsAlreadyThere() throws Exception {
		open();
		String first = link();
		use("stop");
		assertEquals("VS Code is off.", steve.messages().getLast());
		tickUntil(() -> !isOpen());
		website.requests.clear();
		steve.received.clear();
		open();
		assertEquals("VS Code starts...", steve.messages().getFirst());
		assertFalse(link().equals(first), "It's always another password");
		// Only what wasn't there the first time.
		assertEquals(List.of("/own/1.5.0"), website.requests.stream().map(TestWebsite.Request::path).toList());
		assertEquals(2, started.size());
	}

	/** The first line that this one gets when it's on already. */
	private String again(FakeSender who) throws InterruptedException {
		who.received.clear();
		vscode.run("", who.sender());
		tickUntil(() -> who.messages().size() == 3);
		return who.messages().getFirst();
	}

	@Test
	void whenItsOnTheLinkComesAgain() throws Exception {
		open();
		String rest = link().substring("https://203.0.113.7".length());
		again(steve);
		assertEquals("https://203.0.113.7" + rest, link());
		assertEquals(1, started.size());
	}

	/** Many hosts tell browsers that pages with their name have an official certificate, and then nobody can open one with ours. */
	@Test
	void theLinkHasNumbers() throws Exception {
		open();
		String rest = link().substring("https://203.0.113.7".length());
		// Nobody else can use these numbers, or there are none.
		for (String name : List.of("localhost", "192.168.1.5", "inside.example.com", "only6.example.com", "unknown.example.com")) {
			steve.joined = InetSocketAddress.createUnresolved(name, 25565);
			again(steve);
			assertEquals("https://" + name + rest, link());
		}
	}

	@Test
	void theConsoleGetsTheWholeLink() throws Exception {
		open();
		String rest = link().substring("https://203.0.113.7".length());
		FakeSender console = FakeSender.console();
		assertEquals("VS Code is on https://198.51.100.4" + rest, again(console));
		for (Page page : List.<Page>of(_ -> new Answer(503, "Try later"), _ -> new Answer(200, "<html>Log in first</html>"))) {
			website.page("/address", page);
			assertEquals("VS Code is on https://ADDRESS" + rest + " with the address of your server for ADDRESS, as numbers like 203.0.113.7.", again(console));
		}
		config.set("web-address", "https://node5.example.com:25570");
		settings.read();
		assertEquals("VS Code is on https://203.0.113.5" + rest, again(console));
	}

	@Test
	void itOnlyStartsOnce() throws Exception {
		use("");
		use("");
		assertEquals("VS Code is on its way. The link comes when it's there.", steve.messages().getLast());
		tickUntil("Only for you");
		assertEquals(1, started.size());
	}

	@Test
	void itStartsWithOurSettings() throws Exception {
		open();
		ProcessBuilder program = started.getFirst();
		Path folder = server.resolve("vscode");
		assertEquals(List.of("sh", "-c", "echo 1000 > /proc/self/oom_score_adj; exec nice -n 10 \"$@\"", "sh", folder.resolve("code-4.151.0/bin/code-server").toString(),
				"--config", folder.resolve("config.yaml").toString(),
				"--bind-addr", "0.0.0.0:" + port,
				"--cert", folder.resolve("certificate.pem").toString(), "--cert-key", folder.resolve("key.pem").toString(),
				"--auth", "password",
				"--user-data-dir", folder.resolve("data").toString(),
				"--extensions-dir", folder.resolve("extensions").toString(),
				"--i18n", folder.resolve("login.json").toString(),
				"--app-name", "script.java",
				"--idle-timeout-seconds", "1800", "--reconnection-grace-time", "600",
				"--disable-telemetry", "--disable-update-check", "--disable-workspace-trust", "--disable-getting-started-override", "--disable-proxy",
				"--enable-remote-storage", "--ignore-last-opened",
				folder.resolve("script.java.code-workspace").toString()), program.command());
		assertEquals(link().split("#")[1], program.environment().get("PASSWORD"));
		assertEquals(folder.resolve("home").toString(), program.environment().get("HOME"));
		// It also works when someone moves the server to another computer.
		assertEquals("[{\"path\":\"../plugins/script.java\",\"name\":\"script.java\"}]", workspace().get("folders").toString());
		JsonObject settings = serverSettings();
		assertEquals(System.getProperty("java.home"), settings.get("java.jdt.ls.java.home").getAsString());
		assertTrue(settings.get("java.jdt.ls.vmargs").getAsString().startsWith("-javaagent:\"" + ownJar + "\" "), settings.toString());
		JsonObject libraries = settings.getAsJsonObject("java.project.referencedLibraries");
		assertEquals(jars.stream().map(Path::toString).toList(), texts(libraries.getAsJsonArray("include")));
		assertEquals("{\"" + jars.getFirst().toString().replace("\\", "\\\\") + "\":\""
				+ folder.resolve("explanations/paper-api-26.4.1.build.91-beta-sources.jar").toString().replace("\\", "\\\\") + "\"}",
				libraries.getAsJsonObject("sources").toString());
		assertEquals("what Paper says", Files.readString(folder.resolve("explanations/paper-api-26.4.1.build.91-beta-sources.jar")));
	}

	@Test
	void theKeyBelongsToTheCertificate() throws Exception {
		open();
		X509Certificate certificate = certificate();
		assertEquals("CN=script.java", certificate.getSubjectX500Principal().getName());
		assertEquals(List.of(List.of(2, "script.java")), List.copyOf(certificate.getSubjectAlternativeNames()));
		// Apple doesn't take any that work for more than 825 days.
		assertTrue(days() > 700 && days() <= 825, days() + " days");
		String key = Files.readString(server.resolve("vscode/key.pem"));
		assertTrue(key.matches("-----BEGIN PRIVATE KEY-----\n([\\w+/=]{1,64}\n)+-----END PRIVATE KEY-----\n"), "It isn't a key like others");
		byte[] content = Base64.getMimeDecoder().decode(key.replaceAll("-----.*-----", ""));
		Signature signature = Signature.getInstance("SHA256withECDSA");
		signature.initSign(KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(content)));
		signature.update(content);
		byte[] signed = signature.sign();
		signature.initVerify(certificate);
		signature.update(content);
		assertTrue(signature.verify(signed));
	}

	/** Browsers remember it, and then they don't warn again. */
	@Test
	void theCertificateStaysUntilItsOld() throws Exception {
		folder.prepare(_ -> {});
		X509Certificate first = certificate();
		String key = Files.readString(server.resolve("vscode/key.pem"));
		folder.prepare(_ -> {});
		assertEquals(first, certificate());
		assertEquals(key, Files.readString(server.resolve("vscode/key.pem")));
		folder.certificate().make(20);
		assertTrue(days() < 21, days() + " days");
		folder.prepare(_ -> {});
		assertTrue(days() > 700, days() + " days");
		for (String broken : List.of("certificate.pem", "key.pem")) {
			first = certificate();
			Files.delete(server.resolve("vscode/" + broken));
			folder.prepare(_ -> {});
			assertNotEquals(first, certificate(), broken);
		}
		write("vscode/certificate.pem", "half");
		folder.prepare(_ -> {});
		assertTrue(days() > 700, days() + " days");
	}

	/** Someone who has an own domain also has these two, and then browsers don't warn. */
	@Test
	void anotherCertificateIsUsed() throws Exception {
		write("vscode/fullchain.pem", "from someone official");
		write("vscode/privkey.pem", "a key");
		open();
		List<String> program = started.getFirst().command();
		assertEquals(List.of("--cert", server.resolve("vscode/fullchain.pem").toString(), "--cert-key", server.resolve("vscode/privkey.pem").toString()),
				program.subList(program.indexOf("--cert"), program.indexOf("--cert") + 4));
		assertFalse(files().contains("certificate.pem"), files().toString());
		assertEquals("from someone official", Files.readString(server.resolve("vscode/fullchain.pem")));
		assertFalse(steve.messages().toString().contains("warns"), steve.messages().toString());
		// It's for this name.
		assertTrue(link().startsWith("https://play.example.com:" + port + "/login#"), link());
		FakeSender console = FakeSender.console();
		vscode.run("", console.sender());
		tickUntil(() -> console.messages().size() == 2);
		assertEquals("VS Code is on " + link().replace("play.example.com", "ADDRESS") + " with the address of your server for ADDRESS.", console.messages().getFirst());
		use("stop");
		tickUntil(() -> !isOpen());
		// Without the key it's no use.
		Files.delete(server.resolve("vscode/privkey.pem"));
		steve.received.clear();
		open();
		assertTrue(started.getLast().command().contains(server.resolve("vscode/certificate.pem").toString()), started.getLast().command().toString());
		assertTrue(steve.messages().toString().contains("warns"), steve.messages().toString());
	}

	/** Without a package line, a file in a folder isn't in a package. VS Code thinks so when it doesn't know better. */
	@Test
	void itKnowsWhereTheCodeStarts() throws Exception {
		write("plugins/script.java/scripts/games/ball/Football.java", "public class Football extends Script {}");
		write("plugins/script.java/scripts/-old/Shop.java", "public class Shop extends Script {}");
		write("plugins/script.java/shared/com/example/Names.java", "// Names\npackage com.example;\n\npublic class Names {}");
		write("plugins/script.java/shared/util/Other.java", "package elsewhere;");
		Files.createDirectories(scripts.resolve("scripts/empty"));
		Files.createDirectories(scripts.resolve("scripts/.history"));
		open();
		assertEquals(List.of("scripts", "scripts/empty", "scripts/games/ball", "shared", "shared/util"), sources());
		write("plugins/script.java/scripts/empty/New.java", "package empty;");
		write("plugins/script.java/scripts/games/Race.java", "public class Race extends Script {}");
		jars.add(server.resolve("libraries/more.jar"));
		tickUntil(() -> {
			try {
				return sources().equals(List.of("scripts", "scripts/games", "scripts/games/ball", "shared", "shared/util"));
			} catch (IOException | RuntimeException e) {
				return false;
			}
		});
		assertEquals(jars.getLast().toString(), texts(serverSettings().getAsJsonObject("java.project.referencedLibraries").getAsJsonArray("include")).getLast());
	}

	@Test
	void ownSettingsStay() throws Exception {
		write("vscode/data/User/settings.json", "{\"workbench.colorTheme\": \"Light Modern\"}");
		write("vscode/data/User/snippets/script.java.code-snippets", "old");
		write("vscode/data/Machine/settings.json", "{}");
		write("vscode/script.java.code-workspace", """
				{
					// My own
					"folders": [{"path": "../plugins/script.java"}, {"path": ".."}],
					"settings": {"editor.fontSize": 18, "java.project.sourcePaths": ["old"]}
				}
				""");
		open();
		assertEquals("{\"workbench.colorTheme\": \"Light Modern\"}", Files.readString(server.resolve("vscode/data/User/settings.json")));
		assertTrue(serverSettings().has("java.jdt.ls.vmargs"));
		assertTrue(Files.readString(server.resolve("vscode/data/User/snippets/script.java.code-snippets")).contains("extends Script {"));
		assertEquals("{\"folders\":[{\"path\":\"../plugins/script.java\"},{\"path\":\"..\"}],"
				+ "\"settings\":{\"editor.fontSize\":18,\"java.project.sourcePaths\":[\"scripts\",\"shared\"]}}", workspace().toString());
	}

	@Test
	void aBrokenWorkspaceIsMadeAgain() throws Exception {
		for (String broken : List.of("", "{\"folders\": ", "[]", "{\"settings\": 5}")) {
			write("vscode/script.java.code-workspace", broken);
			folder.writeSettings();
			assertEquals("{\"folders\":[{\"path\":\"../plugins/script.java\",\"name\":\"script.java\"}],"
					+ "\"settings\":{\"java.project.sourcePaths\":[\"scripts\",\"shared\"]}}", workspace().toString());
			folder = folder("Linux", "amd64");
		}
	}

	@Test
	void olderVersionsGo() throws Exception {
		write("vscode/code-4.99.0/bin/code-server", "old");
		write("vscode/extensions/redhat.java-1.9.0-universal/package.json", "old");
		write("vscode/extensions/other.keys-1.0.0/package.json", "own");
		write("vscode/extensions/extensions.json", "[]");
		write("vscode/explanations/paper-api-26.4.build.3-stable-sources.jar", "old");
		// A server that was off too early.
		write("vscode/unpacked/half", "");
		write("vscode/download", "half");
		open();
		assertEquals(List.of("certificate.pem",
				"code-4.151.0/bin/code-server",
				"code-4.151.0/lib/vscode/extensions/java/package.json",
				"code-4.151.0/node_modules/@microsoft/copilot-sdk/index.js",
				"config.yaml",
				"data/Machine/settings.json",
				"data/User/settings.json",
				"data/User/snippets/script.java.code-snippets",
				"explanations/paper-api-26.4.1.build.91-beta-sources.jar",
				"extensions/other.keys-1.0.0/package.json",
				"extensions/redhat.java-1.59.0-universal/package.json",
				"extensions/redhat.java-1.59.0-universal/server/plugins/jdt.jar",
				"key.pem",
				"log.txt",
				"login.json",
				"script.java.code-workspace"), files());
	}

	@Test
	void aNewerJavaExtensionStays() throws Exception {
		write("vscode/code-4.151.0/bin/code-server", "");
		write("vscode/extensions/redhat.java-1.100.0-universal/package.json", "newer");
		open();
		assertEquals("VS Code starts...", steve.messages().getFirst());
		assertTrue(files().contains("extensions/redhat.java-1.100.0-universal/package.json"), files().toString());
		assertFalse(files().contains("extensions/redhat.java-1.59.0-universal/package.json"), files().toString());
	}

	@Test
	void aWrongFileIsntUsed() throws Exception {
		website.page("/java.vsix", "something else");
		use("");
		tickUntil("Can't start VS Code");
		assertEquals("Can't start VS Code: what 127.0.0.1 sent isn't the right file.", steve.messages().getLast());
		assertEquals(List.of("code-4.151.0/bin/code-server",
				"code-4.151.0/lib/vscode/extensions/java/package.json",
				"code-4.151.0/node_modules/@microsoft/copilot-sdk/index.js"), files());
		// It goes on where it was.
		website.page("/java.vsix", extension());
		website.requests.clear();
		steve.received.clear();
		open();
		assertEquals("VS Code isn't on this server yet, so it gets downloaded. That's 53 MB.", steve.messages().getFirst());
		assertEquals("/java.vsix", website.requests.getFirst().path());
	}

	@Test
	void theWebsiteDoesntAnswer() throws Exception {
		website.page("/code.tar.gz", _ -> new Answer(503, "Try later"));
		use("");
		tickUntil("Can't start VS Code");
		assertEquals("Can't start VS Code: 127.0.0.1 answers with error 503: it has a problem itself.", steve.messages().getLast());
		assertEquals(List.of(), files());
	}

	@Test
	void whenItDoesntStartTheLogSaysWhy() throws Exception {
		isBroken = true;
		use("");
		tickUntil("Can't start VS Code");
		assertEquals("Can't start VS Code: libc is missing. There's more in vscode/log.txt.", steve.messages().getLast());
		isBroken = false;
		steve.received.clear();
		open();
	}

	@Test
	void whenItStopsTheConsoleKnows() throws Exception {
		open();
		stopItself(0);
		assertEquals(List.of("VS Code is off, because nobody had it open for 30 minutes."), platform.logged());
		steve.received.clear();
		open();
		stopItself(137);
		assertEquals("VS Code stopped with error 137. There's more in vscode/log.txt.", platform.logged().getLast());
		use("stop");
		assertEquals("VS Code isn't on.", steve.messages().getLast());
	}

	private void stopItself(int code) throws InterruptedException {
		int before = platform.logged().size();
		try {
			Web.text(Web.to(URI.create("http://127.0.0.1:" + port + "/stop?" + code)).build());
		} catch (WebException e) {
			// It can't answer any more.
		}
		tickUntil(() -> platform.logged().size() > before);
	}

	@Test
	void itStopsWhileItStarts() throws Exception {
		use("");
		use("stop");
		assertEquals("VS Code is off.", steve.messages().getLast());
		int messages = steve.messages().size();
		Thread.sleep(300);
		platform.tick(5);
		assertEquals(messages, steve.messages().size(), steve.messages().toString());
		open();
	}

	@Test
	void thePortHasToBeFree() throws Exception {
		try (ServerSocket other = new ServerSocket(port)) {
			use("");
			tickUntil("Can't start VS Code");
			String problem = steve.messages().getLast();
			assertTrue(problem.startsWith("Can't start VS Code: the port " + port + " doesn't work ("), problem);
			assertTrue(problem.endsWith("). Set vscode-port in config.yml to another one that your host opened, and use /script reload all."), problem);
			assertEquals(port, other.getLocalPort());
		}
		assertEquals(List.of(), website.requests);
		config.set("vscode-port", 0);
		settings.read();
		use("");
		assertEquals("vscode-port in config.yml has to be the number of a port, like 8080.", steve.messages().getLast());
	}

	@Test
	void itNeedsMemory() throws Exception {
		freeMemory = 420_000_000;
		use("");
		assertEquals(List.of("VS Code needs 1.5 GB of memory, and when Minecraft takes all that it may, only 0.4 GB are left. Give the server more, or Minecraft"
				+ " less (-Xmx).",
				"/script vscode anyway starts it even so. When the memory isn't enough, VS Code goes off, and not Minecraft."), steve.messages());
		assertEquals(List.of(), website.requests);
		use("anyway");
		tickUntil("Only for you");
	}

	@Test
	void itNeedsLinux() {
		vscode = on("Windows 11", "amd64");
		use("");
		vscode = on("Linux", "riscv64");
		use("");
		String rest = " Use /script project instead. Then IntelliJ IDEA or VS Code on your own computer can open the scripts.";
		assertEquals(List.of("VS Code on a web page needs a server with Linux on a usual processor, and this one has Windows 11 (amd64)." + rest,
				"VS Code on a web page needs a server with Linux on a usual processor, and this one has Linux (riscv64)." + rest), steve.messages());
	}

	@Test
	void otherWordsShowWhatThereIs() {
		use("stopp");
		assertEquals(List.of("Use /script vscode to open VS Code on a web page, and /script vscode stop to turn it off."), steve.messages());
	}

	@Test
	void theRightFilesAreKnown() {
		List<Download> all = new ArrayList<>(VsCodeFolder.DOWNLOADS.code().values());
		all.add(VsCodeFolder.DOWNLOADS.java());
		for (Download each : all) {
			assertTrue(each.address().startsWith("https://"), each.address());
			assertTrue(each.sha256().matches("[0-9a-f]{64}"), each.sha256());
		}
	}
}
