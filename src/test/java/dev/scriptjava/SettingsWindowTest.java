package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.Form.Checkbox;
import dev.scriptjava.Form.Choice;
import dev.scriptjava.Form.Field;
import dev.scriptjava.Form.Text;
import dev.scriptjava.internal.ScriptCompiler;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** /script settings: changing the settings of a script in a window in the game. */
class SettingsWindowTest {
	private static final ScriptCompiler COMPILER = new ScriptCompiler(TestClasspath.paths());
	private static final String SHOP = """
			class Shop extends Script {
				enum Look { PLAIN, FANCY, GOLDEN }
				record Kit(String name, int price) {}

				final int price = setting("price", 10, "What a sword costs", "in coins");
				final boolean open = setting("open", true);
				final String hello = setting("messages.hello", "<green>Welcome!");
				final Look look = setting("look", Look.PLAIN);
				final List<String> worlds = setting("worlds", List.of("world"), "Where the shop is");
				final Kit kit = setting("kit", new Kit("Starter", 5));

				public void load() {
					command("shop", (sender, args) -> send(sender, escape(price + " " + open + " " + hello + " " + look + " " + worlds + " " + kit.price())));
				}
			}
			""";
	private static final String FILE = """
			# The settings of Shop.java. When you save this file, the script loads again.

			# What a sword costs
			# in coins
			price: 10

			open: true

			messages:
			  hello: <green>Welcome!

			look: PLAIN

			# Where the shop is
			worlds:
			- world

			kit:
			  name: Starter
			  price: 5
			""";
	private static final String MORE = """
			class More extends Script {
				record Area(int x, int z) {}

				public void load() {
					setting("rules", List.of("Be nice", "", "  Really"), "What everyone hears when they come here for the first time, and later too");
					setting("levels", List.of(5, 10));
					setting("block", Material.STONE);
					setting("start", LocalTime.of(20, 0));
					setting("long", "one\\ntwo");
					setting("areas", List.of(new Area(1, 2)));
					setting("prices", Map.of("CAKE", 5));
					setting("none", List.of());
					setting("slots", new int[] {1, 2});
				}
			}
			""";

	@TempDir
	private Path folder;
	private final FakePlatform platform = new FakePlatform();
	private final FakeSender steve = FakeSender.player("Steve", "script.run");
	private ScriptManager manager;
	private AdminCommand command;

	@BeforeEach
	void setUp() throws IOException {
		Path scripts = Files.createDirectories(folder.resolve("scripts"));
		Files.writeString(scripts.resolve("Shop.java"), SHOP);
		Files.writeString(scripts.resolve("Hello.java"), "class Hello extends Script { public void load() {} }");
		Files.writeString(scripts.resolve("Bad.java"), "class Bad extends Script {}");
		manager = new ScriptManager(scripts, folder.resolve("shared"), folder.resolve("settings"), COMPILER, platform,
				new ErrorReporter(platform, () -> 0), getClass().getClassLoader(), ScriptFolderTest.noLibraries(platform));
		Settings settings = new Settings(() -> YamlConfiguration.loadConfiguration(folder.resolve("config.yml").toFile()));
		command = new AdminCommand(manager, platform, settings, _ -> {}, (_, _) -> {}, _ -> {}, folder);
		manager.loadAll();
	}

	@AfterEach
	void unload() {
		manager.unloadAll();
	}

	@AfterAll
	static void close() {
		COMPILER.close();
	}

	private void run(FakeSender who, String... args) {
		assertTrue(command.onCommand(who.sender(), null, "script", args));
	}

	private void load(String name, String code) throws IOException {
		Files.writeString(folder.resolve("scripts/" + name + ".java"), code);
		run(steve, "reload", name);
		assertTrue(steve.messages().getLast().startsWith("Loaded " + name), steve.messages().toString());
	}

	private Form form() {
		return platform.forms.get(steve.player());
	}

	private CodeWindow window() {
		return platform.windows.get(steve.player());
	}

	private List<String> labels() {
		return form().fields.stream().map(field -> Script.plain(Script.text(field.label()))).toList();
	}

	private List<String> lines() {
		return form().lines.stream().map(line -> Script.plain(Script.text(line))).toList();
	}

	/** The one for the setting that starts like this. */
	private Field field(String label) {
		return form().fields.stream().filter(field -> Script.plain(Script.text(field.label())).startsWith(label)).findFirst().orElseThrow();
	}

	/** Presses a button. What isn't in the map stays like it was. */
	private void press(String button, Map<String, Object> typed) {
		Map<String, Object> sent = new HashMap<>();
		for (Field field : form().fields) {
			sent.put(field.name(), switch (field) {
				case Text text -> text.start();
				case Checkbox checkbox -> checkbox.start();
				case Choice choice -> choice.start();
				default -> throw new IllegalStateException(field.toString());
			});
		}
		typed.forEach((label, value) -> sent.put(field(label).name(), value));
		Form form = platform.forms.remove(steve.player());
		form.clicked(steve.player(), form.buttons.stream().filter(each -> Script.plain(Script.text(each.text())).equals(button)).findFirst().orElseThrow(),
				AskTest.sent(sent));
		platform.tick(1);
	}

	private Path path(String script) {
		return folder.resolve("settings/" + script + ".yml");
	}

	private String file() throws IOException {
		return Files.readString(path("Shop"));
	}

	private String shop() {
		platform.type("shop", steve);
		return steve.messages().getLast();
	}

	@Test
	void everySettingHasAPlace() throws IOException {
		assertEquals(FILE, file());
		run(steve, "settings", "shop");
		assertEquals("Settings of Shop", form().title);
		assertEquals(List.of("price - What a sword costs in coins", "open", "messages.hello", "look", "worlds - Where the shop is"), labels());
		assertEquals("10", ((Text) field("price")).start());
		assertEquals(true, ((Checkbox) field("open")).start());
		assertEquals("<green>Welcome!", ((Text) field("messages")).start());
		assertEquals("PLAIN", ((Choice) field("look")).start());
		assertEquals(List.of("PLAIN", "FANCY", "GOLDEN"), ((Choice) field("look")).options());
		assertTrue(((Text) field("worlds")).isLong());
		assertEquals(List.of("Only the file has kit."), lines());
		assertEquals(List.of("Save", "Open the file", "Close"), form().buttons.stream().map(button -> Script.plain(Script.text(button.text()))).toList());
	}

	@Test
	void savingChangesTheFileAndTheScript() throws IOException {
		assertEquals("10 true <green>Welcome! PLAIN [world] 5", shop());
		run(steve, "settings", "Shop");
		press("Save", Map.of("price", " 25", "open", false, "messages", "<red>Closed: today", "look", "GOLDEN", "worlds", "world\nworld_nether\n\n"));
		assertNull(form());
		assertTrue(steve.messages().getLast().matches("Reloaded Shop in \\d+ ms\\."), steve.messages().getLast());
		assertEquals(FILE.replace("price: 10", "price: 25").replace("open: true", "open: false").replace("hello: <green>Welcome!", "hello: '<red>Closed: today'")
				.replace("look: PLAIN", "look: GOLDEN").replace("- world\n", "- world\n- world_nether\n"), file());
		assertEquals("25 false <red>Closed: today GOLDEN [world, world_nether] 5", shop());
		run(steve, "settings", "Shop");
		assertEquals("GOLDEN", ((Choice) field("look")).start());
		assertEquals("world\nworld_nether", ((Text) field("worlds")).start());
	}

	@Test
	void mistakesComeBack() throws IOException {
		run(steve, "settings", "Shop");
		press("Save", Map.of("price", "a lot", "open", false));
		assertEquals("'price' in settings/Shop.yml is \"a lot\", and that isn't a number.", lines().getFirst());
		assertEquals("a lot", ((Text) field("price")).start());
		assertEquals(false, ((Checkbox) field("open")).start());
		assertEquals(FILE, file());
		press("Save", Map.of("price", "7"));
		assertEquals("7 false <green>Welcome! PLAIN [world] 5", shop());
	}

	@Test
	void whatOthersChangeMeanwhileStays() throws IOException {
		run(steve, "settings", "Shop");
		String theirs = FILE.replace("name: Starter", "name: Best").replace("price: 5", "price: 6");
		Files.writeString(path("Shop"), theirs);
		press("Save", Map.of("price", "7"));
		assertEquals(theirs.replace("price: 10", "price: 7"), file());
		assertEquals("7 true <green>Welcome! PLAIN [world] 6", shop());
	}

	@Test
	void otherButtons() throws IOException {
		run(steve, "settings", "Shop");
		press("Close", Map.of("price", "7"));
		assertNull(form());
		run(steve, "settings", "Shop");
		press("Save", Map.of());
		assertEquals("Nothing changed.", steve.messages().getLast());
		run(steve, "settings", "Shop");
		press("Open the file", Map.of("price", "7", "messages", "Hi", "open", false));
		assertEquals("settings/Shop.yml", window().title());
		assertEquals(FILE.replace("price: 10", "price: 7").replace("hello: <green>Welcome!", "hello: Hi").replace("open: true", "open: false"), window().code());
		assertEquals(FILE, file());
	}

	@Test
	void allKindsOfSettingsFit() throws IOException {
		load("More", MORE);
		run(steve, "settings", "More");
		assertEquals(List.of("rules - What everyone hears when they come here for the first…", "levels", "block", "start", "long", "none", "slots"), labels());
		assertEquals(List.of("Only the file has areas and prices."), lines());
		assertEquals("Be nice\n\n  Really", ((Text) field("rules")).start());
		assertEquals("STONE", ((Text) field("block")).start());
		assertEquals("20:00", ((Text) field("start")).start());
		assertEquals("one\ntwo", ((Text) field("long")).start());
		assertTrue(((Text) field("long")).isLong());
		assertEquals("", ((Text) field("none")).start());
		assertEquals("1\n2", ((Text) field("slots")).start());

		press("Save", Map.of("levels", "5\n2.5"));
		assertEquals("'levels' in settings/More.yml is \"2.5\", and that isn't a whole number.", lines().getFirst());
		press("Save", Map.of("rules", "Be nice\n\n  Really\n<red>Stop \n\n", "levels", " 5 \n\n20", "block", "oak planks", "start", "21:30",
				"long", "one\n\ntwo\n", "none", "x", "slots", "3"));
		assertNull(form(), steve.messages().toString());
		assertEquals("""
				# The settings of More.java. When you save this file, the script loads again.

				# What everyone hears when they come here for the first time, and later too
				rules:
				- Be nice
				- ''
				- '  Really'
				- '<red>Stop '

				levels:
				- 5
				- 20

				block: oak planks

				start: '21:30'

				long: |
				  one

				  two

				areas:
				- x: 1
				  z: 2

				prices:
				  CAKE: 5

				none:
				- x

				slots:
				- 3
				""", Files.readString(path("More")));
		run(steve, "settings", "More");
		press("Save", Map.of("rules", "", "slots", ""));
		run(steve, "settings", "More");
		assertEquals("", ((Text) field("rules")).start());
		assertEquals("", ((Text) field("slots")).start());
	}

	@Test
	void aGameCanSendAllOfIt() throws IOException {
		load("Many", "class Many extends Script { public void load() { for (int i = 1; i <= 50; i++) setting(\"text\" + i, \"x\"); } }");
		run(steve, "settings", "Many");
		assertTrue(form().fields.size() > 30);
		assertTrue(lines().getFirst().matches("Only the file has text\\d\\d, .*, text49 and text50\\."), lines().toString());
		// It's how Minecraft counts, and with more than this it says goodbye.
		assertTrue(form().fields.stream().mapToInt(field -> 110 + 2 * ((Text) field).most()).sum() < 32_000);
	}

	@Test
	void brokenFilesOpenAsText() throws IOException {
		Files.writeString(path("Shop"), "price: 10\nworlds: [\n");
		run(steve, "settings", "Shop");
		assertNull(form());
		assertEquals("settings/Shop.yml", window().title());
		assertTrue(FakeSender.plain(window().lines().getFirst()).startsWith("It can't be read: line 3: "), window().lines().toString());
	}

	@Test
	void wrongValuesGetCorrected() throws IOException {
		Files.writeString(path("Shop"), FILE.replace("open: true", "open: maybe").replace("price: 10", "price: many"));
		run(steve, "settings", "Shop");
		assertEquals("many", ((Text) field("price")).start());
		assertEquals(true, ((Checkbox) field("open")).start());
		press("Save", Map.of());
		assertEquals("'price' in settings/Shop.yml is \"many\", and that isn't a number.", lines().getFirst());
		press("Save", Map.of("price", "5"));
		assertEquals(FILE.replace("price: 10", "price: 5"), file());
	}

	@Test
	void theFileCanBeGone() throws IOException {
		Files.delete(path("Shop"));
		run(steve, "settings", "Shop");
		assertEquals("10", ((Text) field("price")).start());
		press("Save", Map.of("price", "5"));
		assertEquals("5 true <green>Welcome! PLAIN [world] 5", shop());
		assertTrue(file().startsWith("# What a sword costs\n# in coins\nprice: 5\n\nopen: true\n"), file());
	}

	@Test
	void notEveryScriptHasOne() {
		FakeSender alex = FakeSender.player("Alex");
		run(alex, "settings", "Shop");
		assertTrue(alex.messages().getLast().startsWith("Operators can't run code or change scripts"), alex.messages().getLast());
		FakeSender console = FakeSender.console();
		run(console, "settings", "Shop");
		assertEquals("Only players have a window for that. The files are in plugins/script.java.", console.messages().getLast());
		run(steve, "settings");
		assertEquals("Which script? Use /script settings <script>.", steve.messages().getLast());
		run(steve, "settings", "Hello");
		assertEquals("Hello has no settings. A script makes one with setting(\"name\", 5).", steve.messages().getLast());
		run(steve, "settings", "Bad");
		assertEquals("Bad isn't running, and it has no settings yet.", steve.messages().getLast());
		run(steve, "settings", "Nothing");
		assertEquals("There's no script called Nothing.", steve.messages().getLast());
		assertNull(form());
		assertEquals(List.of("Shop"), command.onTabComplete(steve.sender(), null, "script", new String[] {"settings", ""}));

		run(steve, "info", "Shop");
		assertTrue(steve.messages().contains("Click here to change its settings."), steve.messages().toString());
		run(steve, "disable", "Shop");
		run(steve, "settings", "Shop");
		assertNull(form());
		assertEquals("settings/Shop.yml", window().title());
	}
}
