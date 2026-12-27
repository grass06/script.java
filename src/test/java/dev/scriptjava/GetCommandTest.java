package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.internal.ScriptCompiler;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GetCommandTest {
	private static final ScriptCompiler COMPILER = new ScriptCompiler(TestClasspath.paths());
	private static final String SHOP = "public class Shop extends Script { public void load() { command(\"shop\", (sender, args) -> {}); } }";

	@TempDir
	private Path folder;
	@TempDir
	private Path sharedFolder;
	@TempDir
	private Path settingsFolder;
	/** The one of the plugin. */
	@TempDir
	private Path home;
	private final FakePlatform platform = new FakePlatform();
	private final FakeSender steve = FakeSender.player("Steve");
	private ScriptManager manager;
	private GetCommand command;
	private TestWebsite website;

	@BeforeEach
	void setUp() throws IOException {
		manager = new ScriptManager(folder, sharedFolder, settingsFolder, COMPILER, platform, new ErrorReporter(platform, () -> 0),
				getClass().getClassLoader(), ScriptFolderTest.noLibraries(platform));
		command = new GetCommand(manager, platform, home);
		website = new TestWebsite();
	}

	@AfterEach
	void tearDown() {
		website.close();
		manager.unloadAll();
	}

	@AfterAll
	static void close() {
		COMPILER.close();
	}

	@Test
	void savesAScriptThatDoesNotRunYet() throws IOException {
		website.page("/shop", SHOP);
		get(website.address("/shop"));
		assertEquals(List.of("Asking 127.0.0.1...", "Shop is in scripts/-Shop.java now. It's disabled, so it doesn't run yet.",
				"A script can do anything on the server's computer, so read it before you turn it on.", "Click here to read it.",
				"Click here to turn it on."), steve.messages());
		assertEquals(SHOP, Files.readString(folder.resolve("-Shop.java")));
		assertEquals("run_command /script edit Shop", click(steve.received.get(3)));
		assertEquals("suggest_command /script enable Shop", click(steve.received.get(4)));
		assertFalse(manager.isLoaded("Shop"));
		manager.enable("Shop", steve.sender());
		assertTrue(manager.isLoaded("Shop"));

		// The console can't click.
		FakeSender console = FakeSender.console();
		website.page("/other", SHOP.replace("Shop", "Other"));
		command.run(website.address("/other"), console.sender());
		assertEquals("A script can do anything on the server's computer, so read it before you turn it on with /script enable Other.",
				console.messages().getLast());
	}

	private static String click(Component text) {
		return text.clickEvent().action() + " " + ((ClickEvent.Payload.Text) text.clickEvent().payload()).value();
	}

	@Test
	void keepsWhatIsThere() throws IOException {
		Files.writeString(folder.resolve("shop.java"), "mine");
		website.page("/shop", SHOP);
		get(website.address("/shop"));
		assertEquals("There's a script called shop already.", steve.messages().getLast());
		assertEquals("mine", Files.readString(folder.resolve("shop.java")));
		assertFalse(Files.exists(folder.resolve("-Shop.java")));
	}

	@Test
	void saysWhatIsWrong() {
		website.page("/page", "\n<!DOCTYPE html><html>class Shop extends Script</html>");
		website.page("/plugin", "public class Shop extends JavaPlugin {}");
		website.page("/comment", "// class Shop extends Script\n/* class Shop\n extends Script */ class Other {}");
		website.page("/data.zip", "PK something".getBytes());
		get("");
		get("Shop");
		get("http://example.com/Shop.java");
		get("https://exa{mple.com");
		assertEquals(List.of("From where? Use /script get <link>. The link has to start with https://.",
				"'Shop' isn't a link. It has to start with https://.",
				"Links have to start with https://. With http://, others can change the file on its way to you.",
				"'https://exa{mple.com' isn't a link. It has to start with https://."), steve.messages());
		assertEquals("That's a web page, and not the file itself. For a script, look for a button like \"Raw\" there. For a picture, right click on it"
				+ " and copy its own link.", answer("/page"));
		String nothing = "There's no script, picture or sound behind this link. A script has a class that extends Script.";
		assertEquals(nothing, answer("/plugin"));
		assertEquals(nothing, answer("/comment"));
		assertEquals(nothing, answer("/data.zip"));
		assertEquals("127.0.0.1 answers with error 404: there's nothing at this address.", answer("/gone"));
		assertEquals(List.of(), manager.scan());
	}

	private String answer(String page) {
		get(website.address(page));
		return steve.messages().getLast();
	}

	private void get(String link) {
		command.run(link, steve.sender());
	}

	private static byte[] picture(String kind) throws IOException {
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB), kind, file);
		return file.toByteArray();
	}

	@Test
	void savesPicturesAndSounds() throws IOException {
		byte[] ruby = picture("png");
		website.page("/files/Ruby red.png", ruby);
		get(website.address("/files/Ruby%20red.png?width=16"));
		assertEquals(List.of("Asking 127.0.0.1...", "Ruby red.png is in the folder pack now.",
				"In a script: texture(item(Material.PAPER, \"Ruby red\"), \"Ruby red.png\")"), steve.messages());
		assertEquals("copy_to_clipboard texture(item(Material.PAPER, \"Ruby red\"), \"Ruby red.png\")", click(steve.received.getLast()));
		assertArrayEquals(ruby, Files.readAllBytes(home.resolve("pack/Ruby red.png")));

		website.page("/bell", "OggS and the sound".getBytes());
		assertEquals("In a script: sound(player, \"bell.ogg\")", answer("/bell"));
		assertEquals("OggS and the sound", Files.readString(home.resolve("pack/bell.ogg")));
		website.page("/sword.json", "{\"elements\": []}");
		assertEquals("In a script: texture(item(Material.PAPER, \"sword\"), \"sword.json\")", answer("/sword.json"));
		assertTrue(Files.exists(home.resolve("pack/sword.json")));
	}

	@Test
	void theyCanHaveAnotherName() throws IOException {
		website.page("/image.php", picture("jpg"));
		website.page("/bell", "OggS".getBytes());
		for (String name : List.of("", " gems/red one", " logo.jpg", " pack/logo", " pictures/photo")) get(website.address("/image.php") + name);
		get(website.address("/bell") + " ding.dong");
		assertEquals(List.of("image.jpg is in the folder pack now.", "gems/red one.jpg is in the folder pack now.", "logo.jpg is in the folder pack now.",
				"There's a file called logo.jpg in the folder pack already. Use another name: /script get <link> <name>",
				"photo.jpg is in the folder pictures now.", "ding.dong.ogg is in the folder pack now."),
				steve.messages().stream().filter(message -> message.contains(" the folder ")).toList());
		assertTrue(steve.messages().contains("In a script: picture(\"photo.jpg\", 3)"));
		for (String file : List.of("pack/image.jpg", "pack/gems/red one.jpg", "pack/logo.jpg", "pictures/photo.jpg", "pack/ding.dong.ogg")) {
			assertTrue(Files.exists(home.resolve(file)), file);
		}
	}

	@Test
	void saysWhyAFileDoesNotWork() throws IOException {
		website.page("/song.mp3", "ID3 and the song".getBytes());
		website.page("/broken.png", new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
		website.page("/sword.bbmodel", "{}");
		website.page("/", picture("png"));
		website.page("/bell.ogg", "OggS".getBytes());
		assertEquals("song.mp3 isn't an OGG file, and Minecraft only plays those.", answer("/song.mp3"));
		assertEquals("broken.png isn't a picture that Java can read. Save it as a PNG file.", answer("/broken.png"));
		assertEquals("sword.bbmodel is a project of Blockbench. Export it there: File > Export > Export Block/Item Model.", answer("/sword.bbmodel"));
		assertEquals("How should it be called? Use /script get <link> <name>.", answer("/"));
		assertEquals("Only pictures can be in the folder pictures.", answer("/bell.ogg", "pictures/bell"));
		for (String wrong : List.of("../bell", "/bell", "a//b", ".bell", "a/.b", "C:bell", "pictures/../../x", "a\\b", "what?", "pack/")) {
			assertEquals("'" + wrong + "' can't be the name of a file. It looks like bell, or like games/bell.", answer("/bell.ogg", wrong));
		}
		try (Stream<Path> files = Files.walk(home)) {
			assertEquals(List.of(), files.filter(Files::isRegularFile).toList());
		}
	}

	private String answer(String page, String name) {
		get(website.address(page) + " " + name);
		return steve.messages().getLast();
	}

	@Test
	void findsTheClass() {
		assertEquals("Shop", GetCommand.className("import x.Y;\n/** class A extends Script */\nfinal class Shop extends Script implements Y {}"));
		assertEquals("Shop", GetCommand.className("class Helper {}\nclass Shop\n\textends dev.scriptjava.Script {}"));
		assertEquals("Shop", GetCommand.className("class Page { String site = \"https://x.y\"; }\nclass Shop extends Script {}"));
		assertEquals(null, GetCommand.className("class Shop extends Scripts {}"));
	}

	/** People copy the link of the page that they see. */
	@Test
	void knowsWhereSitesHaveTheCode() {
		assertEquals("https://raw.githubusercontent.com/me/scripts/main/my%20games/Shop.java",
				GetCommand.codeAt("https://github.com/me/scripts/blob/main/my%20games/Shop.java#L3-L5"));
		assertEquals("https://raw.githubusercontent.com/me/scripts/main/Shop.java", GetCommand.codeAt("https://github.com/me/scripts/blob/main/Shop.java?plain=1"));
		assertEquals("https://gist.github.com/me/0a1b2c/raw", GetCommand.codeAt("https://gist.github.com/me/0a1b2c"));
		assertEquals("https://gist.github.com/me/0a1b2c/raw", GetCommand.codeAt("https://gist.github.com/me/0a1b2c/#file-shop-java"));
		assertEquals("https://gitlab.com/me/group/scripts/-/raw/main/Shop.java", GetCommand.codeAt("https://gitlab.com/me/group/scripts/-/blob/main/Shop.java"));
		assertEquals("https://pastebin.com/raw/AbC123", GetCommand.codeAt("https://pastebin.com/AbC123"));
		assertEquals("https://pastebin.com/raw/AbC123", GetCommand.codeAt("https://www.pastebin.com/AbC123/"));
		assertEquals("https://api.pastes.dev/AbC123", GetCommand.codeAt("https://pastes.dev/AbC123"));
		for (String code : List.of("https://pastebin.com/raw/AbC123", "https://raw.githubusercontent.com/me/scripts/main/Shop.java",
				"https://gist.github.com/me/0a1b2c/raw", "https://example.com/Shop.java?key=1")) assertEquals(code, GetCommand.codeAt(code));
	}
}
