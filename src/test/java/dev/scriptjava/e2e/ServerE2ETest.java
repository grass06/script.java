package dev.scriptjava.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.Examples;
import dev.scriptjava.FakeProject;
import dev.scriptjava.TestWebsite;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.ConnectException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.BeforeTestExecutionCallback;
import org.junit.jupiter.api.extension.RegisterExtension;

/** Uses script.java on a real server, the way an admin does. The tests share the server and run in order. */
@Tag("e2e")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ServerE2ETest {
	private static final String MAIN = """
			public class Main extends Script {
				@Override
				public void load() {
					command("e2e", (sender, args) -> log("v1 command got " + String.join("+", args))).aliases("e2ealias");
					command("e2efail", (sender, args) -> {
						Integer.parseInt(args[0]);
					});
					on(ServerCommandEvent.class, event -> {
						if (event.getCommand().startsWith("e2e ")) log("v1 event saw " + event.getCommand());
					});
				}

				@Override
				public void unload() {
					log("v1 unloaded");
				}
			}
			""";

	private static PaperServer server;
	private static Path scripts;
	/** The files that say what runs, as they were before the test. */
	private static Map<Path, byte[]> filesBefore;

	@RegisterExtension
	static final BeforeTestExecutionCallback LOOK = _ -> filesBefore = files();

	/** So that a test that failed halfway doesn't take the next ones with it. */
	@RegisterExtension
	static final AfterTestExecutionCallback TIDY = test -> {
		if (test.getExecutionException().isPresent() && server.isRunning()) tidy();
	};

	private static void tidy() throws IOException, InterruptedException {
		for (String name : List.of("Steve", "Alex", "Bob", "Eve", "Richie")) server.run("robot " + name + " leave");
		for (Path file : files().keySet()) {
			if (!filesBefore.containsKey(file)) Files.delete(file);
		}
		for (Map.Entry<Path, byte[]> file : filesBefore.entrySet()) Files.write(file.getKey(), file.getValue());
		for (int i = 0; i < 20; i++) {
			String said = String.join("\n", server.run("script reload all"));
			if (said.contains("Reloaded ")) return;
			if (!said.contains("already running")) break;
			Thread.sleep(500);
		}
		server.waitFor("Reloaded ");
	}

	private static Map<Path, byte[]> files() throws IOException {
		Map<Path, byte[]> files = new HashMap<>();
		for (String name : List.of("scripts", "shared", "settings", "pack", "config.yml", "texts.yml")) {
			if (Files.notExists(scripts.resolveSibling(name))) continue;
			try (Stream<Path> found = Files.walk(scripts.resolveSibling(name))) {
				for (Path file : found.filter(Files::isRegularFile).toList()) files.put(file, Files.readAllBytes(file));
			}
		}
		return files;
	}

	@BeforeAll
	static void startServer() throws Exception {
		String version = System.getProperty("scriptjava.paper");
		Path cache = Path.of(".e2e-cache");
		server = new PaperServer(cache.resolve("server-" + version), PaperDownload.get(version, cache));
		server.reset();
		Files.copy(Path.of(System.getProperty("scriptjava.jar")), server.plugins().resolve("script.java.jar"));
		for (String other : System.getProperty("scriptjava.serverPlugins").split(File.pathSeparator)) {
			Files.copy(Path.of(other), server.plugins().resolve(Path.of(other).getFileName()));
		}
		// It doesn't have to look for updates here.
		Files.writeString(Files.createDirectories(server.plugins().resolve("PlaceholderAPI")).resolve("config.yml"), """
				check_updates: false
				cloud_enabled: false
				""");
		Files.writeString(Files.createDirectories(server.plugins().resolve("Vault")).resolve("config.yml"), "update-check: false\n");
		// And nobody has to count this server.
		Files.writeString(Files.createDirectories(server.plugins().resolve("bStats")).resolve("config.yml"), "enabled: false\n");
		Files.writeString(Files.createDirectories(server.plugins().resolve("faststats")).resolve("config.properties"),
				"enabled=false\nconsent-screen-shown=true\n");
		HelperPlugin.writeBothTo(server.plugins());
		scripts = server.plugins().resolve("script.java/scripts");
		// Most tests save a script first and reload it by hand after that.
		reloadOnSave(false);
		server.start();
	}

	@AfterAll
	static void killServer() {
		if (server != null) server.kill();
	}

	@Test
	@Order(10)
	void theExampleWorksRightAfterInstalling() {
		assertTrue(server.allLines().stream().anyMatch(line -> line.contains("[script.java] Loaded 0 scripts in ")));
		assertTrue(Files.exists(scripts.resolve("-Welcome.java")));
		assertHas(server.run("script list"), "Disabled (1): Welcome");

		server.send("script enable Welcome");
		server.waitFor("Enabled Welcome in ");
		assertHas(server.run("sj list"), "Loaded (1): Welcome");
		server.send("countdown 2");
		server.waitFor("2...");
		server.waitFor("1...");
		server.waitFor("Go!");
		assertHas(server.run("script disable Welcome"), "Disabled Welcome.");
		assertUnknown("countdown 2");
	}

	@Test
	@Order(20)
	void commandsAndEventsWork() throws IOException {
		load("Main", MAIN);
		assertEquals(List.of("v1 event saw e2e a b", "v1 command got a+b"), loggedBy("Main", server.run("e2e a b")));
		assertEquals(List.of("v1 command got c"), loggedBy("Main", server.run("e2ealias c")));
		assertEquals(List.of("v1 command got d"), loggedBy("Main", server.run("script.java:e2e d")));
	}

	@Test
	@Order(30)
	void tasksWork() throws IOException {
		script("Tasks", """
				public class Tasks extends Script {
					private int runs;

					@Override
					public void load() {
						int start = Bukkit.getCurrentTick();
						later(ticks(3), () -> log("later after " + (Bukkit.getCurrentTick() - start)));
						every(ticks(5), timer -> {
							log("every after " + (Bukkit.getCurrentTick() - start));
							if (++runs == 2) timer.cancel();
						});
						async(() -> {
							boolean onMain = Bukkit.isPrimaryThread();
							sync(() -> log("async on main thread: " + onMain + ", sync: " + Bukkit.isPrimaryThread()));
						});
						later(ticks(20), () -> log("done"));
					}
				}
				""");
		int before = server.allLines().size();
		server.send("script reload Tasks");
		server.waitFor("[Tasks] done");
		List<String> said = loggedBy("Tasks", server.allLines().subList(before, server.allLines().size()));
		assertTrue(said.remove("async on main thread: false, sync: true"), said.toString());
		assertEquals(List.of("later after 3", "every after 5", "every after 10", "done"), said);
	}

	@Test
	@Order(40)
	void scriptsCanUseTheServerAndOtherPlugins() throws IOException {
		script("Uses", """
				import e2e.helper.E2EHelper;
				import e2e.paperhelper.E2EPaperHelper;

				public class Uses extends Script {
					@Override
					public void load() {
						log(E2EHelper.greet("scripts"));
						log(E2EPaperHelper.greet("scripts"));
						log("world " + world("world").getName() + ", " + players().size() + " players, plugin " + plugin().getName());
						log("inside the server: " + net.minecraft.server.MinecraftServer.getServer().getPlayerCount());
						broadcast("<red>every<bold>one");
						send(Bukkit.getConsoleSender(), "just <gold>you");
						console("/say from the script");
					}
				}
				""");
		server.send("script reload uses");
		server.waitFor("[Uses] hello scripts from the helper");
		server.waitFor("[Uses] hello scripts from the Paper helper");
		server.waitFor("[Uses] world world, 0 players, plugin script.java");
		server.waitFor("[Uses] inside the server: 0");
		server.waitFor("everyone");
		server.waitFor("just you");
		server.waitFor("Loaded Uses in ");
		// Chat takes a detour, so it's last.
		server.waitFor("[Server] from the script");
	}

	@Test
	@Order(50)
	void argumentsAreChecked() throws IOException {
		load("Args", """
				public class Args extends Script {
					@Override
					public void load() {
						command("e2eargs <item> <world> [size:0.5..2.0]", (sender, args) -> {
							ItemStack item = item(Material.valueOf(args[0]), "<gold>Name", "<gray>Below");
							log(String.join("+", args) + " in " + world(args[1]).getName());
							log(item);
						}).cooldown(hours(1));
						command("e2eargs", "same <item> [world]", (sender, args) -> log(args.item("item") + " " + args.world("world", null)));
					}
				}
				""");
		List<String> said = loggedBy("Args", server.run("e2eargs minecraft:bread World 1.50"));
		assertEquals("BREAD+world+1.50 in world", said.getFirst());
		assertTrue(said.getLast().contains("BREAD") && said.getLast().contains("Name") && said.getLast().contains("Below"), said.getLast());
		assertHas(server.run("e2eargs air world"), "air isn't an item.");
		assertHas(server.run("e2eargs bread nowhere"), "There's no world called nowhere.");
		assertHas(server.run("e2eargs bread world 3"), "3 is too high, the highest is 2.0.");
		assertHas(server.run("e2eargs bread"), "Use /e2eargs <item> <world> [size].");
		assertHas(server.run("e2eargs"), "Use /e2eargs <item> <world> [size] or /e2eargs same <item> [world].");
		assertEquals(List.of("BREAD null"), loggedBy("Args", server.run("e2eargs same bread")));
		// The console never waits.
		assertEquals(2, loggedBy("Args", server.run("e2eargs bread world")).size());
		server.run("script disable Args");
		Files.delete(scripts.resolve("-Args.java"));
	}

	/** Steve is a robot that can click and tell what it sees. */
	@Test
	@Order(60)
	void menusWork() throws IOException {
		loadRobot();
		load("Menus", """
				public class Menus extends Script {
					@Override
					public void load() {
						Menu shop = menu("<green>Shop", 3)
								.button(13, Material.BREAD, "<gold>Bread", player -> {
									log("bread for " + player.getName());
									player.closeInventory();
								})
								.button(14, Material.APPLE, "Apple", (player, click) -> log(click))
								.fill(Material.GRAY_STAINED_GLASS_PANE);
						playerCommand("shop", (player, args) -> {
							shop.open(player);
							ItemStack[] items = player.getOpenInventory().getTopInventory().getContents();
							log(Stream.of(items).map(item -> item.getType().name()).distinct().toList());
						});
						playerCommand("mine", (player, args) -> log(player.getInventory().isEmpty() + " " + player.getItemOnCursor().getType()));
					}
				}
				""");
		server.run("robot Steve join");
		assertEquals(List.of("[GRAY_STAINED_GLASS_PANE, BREAD, APPLE]"), loggedBy("Menus", server.run("robot Steve use shop")));
		assertEquals("Shop | 0", steveSees());
		server.run("robot Steve click 0 left");
		for (String click : List.of("LEFT", "RIGHT", "SHIFT")) {
			server.send("robot Steve click 14 " + click.toLowerCase());
			server.waitFor("[Menus] " + click);
		}
		server.send("robot Steve click 13 left");
		server.waitFor("[Menus] bread for Steve");
		assertEquals("nothing | 0", steveSees());
		assertEquals(List.of("true AIR"), loggedBy("Menus", server.run("robot Steve use mine")));

		server.run("robot Steve use shop");
		assertEquals("Shop | 0", steveSees());
		server.run("script disable Menus");
		assertEquals("nothing | 0", steveSees());
		Files.delete(scripts.resolve("-Menus.java"));
	}

	@Test
	@Order(70)
	void sidebarsWork() throws IOException {
		String text = """
				public class Board extends Script {
					@Override
					public void load() {
						playerCommand("board <show...>", (player, args) -> sidebar(player, "<gold>Board", args[0].split(" ")));
						playerCommand("noboard", (player, args) -> hideSidebar(player));
					}
				}
				""";
		load("Board", text);
		load("Another", text.replace("Board", "Another").replace("board", "another"));
		server.run("robot Steve use board a b c");
		assertEquals("nothing | Board: a, b, c | 5", steveSees());
		server.run("robot Steve use board a b c");
		assertEquals("nothing | Board: a, b, c | 0", steveSees());
		server.run("robot Steve use board a x");
		assertEquals("nothing | Board: a, x | 2", steveSees());

		// The newest is on top. The one below still gets what's new, and it's there again when the other one goes.
		server.run("robot Steve use another one");
		assertTrue(steveSees().startsWith("nothing | Another: one | "));
		server.run("robot Steve use board new");
		assertEquals("nothing | Another: one | 0", steveSees());
		server.run("robot Steve use noanother");
		assertTrue(steveSees().startsWith("nothing | Board: new | "));

		server.run("robot Steve use another one");
		server.run("script disable Board");
		assertTrue(steveSees().startsWith("nothing | Another: one | "));
		server.run("script disable Another");
		assertTrue(steveSees().matches("nothing \\| \\d"));
		server.run("robot Steve leave");
		for (String name : List.of("-Board", "-Another", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Robot");
	}

	@Test
	@Order(80)
	void commandsWorkLikeMinecrafts() throws IOException {
		loadRobot();
		load("Typed", """
				public class Typed extends Script {
					@Override
					public void load() {
						command("e2eall", "<targets> <to:location> <speed:vector> <time>", (sender, args) -> log(args.entities("targets").size()
								+ " " + args.location("to").toVector() + " " + args.vector("speed") + " " + args.time("time"))).aliases("e2ea");
						command("e2ehome", "set <name>", (sender, args) -> log("set " + args.text("name"))).description("Your homes");
						command("e2ehome", "tp <player>", (sender, args) -> log("to " + args.player("player").getName())).permission("e2e.tp");
						command("e2ewarp", "<name>", (sender, args) -> {}).tabComplete((sender, args) -> List.of("spawn"));
						command("e2ewarp", "set <name>", (sender, args) -> {}).permission("e2e.tp");
						playerCommand("e2eme", "<item> [on:yes|no]", (player, args) -> log(player.getName() + " " + args.item("item")));
						command("e2elaunch", "<targets> <vector>", (sender, args) -> log(args.entities("targets").size() + " " + args.vector("vector")));
						command("e2eother", "", (sender, args) -> {
							for (String wrong : List.of("e2eme air", "e2ehome tp Bob", "e2ehome tp")) console(wrong);
							log("no error");
						});
					}
				}
				""");
		server.run("robot Steve join");
		server.run("robot Alex join");
		server.run("op Steve");
		assertEquals(List.of("2 1.5,70.0,-3.5 0.0,10.0,0.0 1200"), loggedBy("Typed", server.run("e2eall @a 1.5 70 -3.5 0,10,0 1m")));
		assertEquals(List.of("1 1.5,70.0,-3.5 0.0,1.0,0.0 30"), loggedBy("Typed", server.run("robot Steve use e2ea @s 1.5 70 -3.5 0 1 0 1.5s")));
		assertHas(server.run("e2eall @e[type=cow] ~ ~ ~ 0,1,0 5s"), "No entity was found");
		assertEquals(List.of("Alex BREAD"), loggedBy("Typed", server.run("execute as Alex run e2eme bread")));
		assertHas(server.run("e2eme bread"), "Only players can use /e2eme.");
		assertHas(server.run("help e2ehome"), "Your homes");
		assertHas(server.run("e2elaunch @a"), "Use /e2elaunch <targets> <vector>.");
		List<String> wrong = server.run("e2elaunch @a 0,1");
		assertHas(wrong, "Write three numbers, like 0,10,0.");
		assertHas(wrong, "...nch @a 0,1<--[HERE]");
		// Another plugin can run it with something wrong.
		wrong = server.run("e2eother");
		for (String line : List.of("Only players can use /e2eme.", "Bob isn't online.", "Use /e2ehome tp <player>.", "no error")) assertHas(wrong, line);

		assertEquals("fits []", typing("Steve", "e2eall @a 1 2 3 0,1,0 5s"));
		assertEquals("fits []", typing("Steve", "e2eall @e[type=cow,limit=1] ~ ~5 ~ 0,1,0 5s"));
		assertEquals("fits []", typing("Steve", "e2elaunch @e[type=minecraft:cow] [0, 10, 0]"));
		assertEquals("red []", typing("Steve", "e2ehome sett x"));
		assertEquals("red [set, tp]", typing("Steve", "e2ehome_"));
		assertEquals("fits [Alex]", typing("Steve", "e2ehome tp A"));
		assertEquals("fits [yes]", typing("Steve", "e2eme minecraft:bread y"));
		assertTrue(typing("Steve", "e2eall_").contains("@e, "), "Minecraft suggests these");
		assertTrue(typing("Steve", "e2eme minecraft:brea").contains("minecraft:bread"));
		assertEquals("red [10s, 1h, 5m]", typing("Steve", "e2eall @a 1 2 3 0,1,0_"));

		// Alex can't use one of them.
		server.run("robot Alex heard");
		assertEquals("red [set]", typing("Alex", "e2ehome_"));
		assertEquals("red [spawn]", typing("Alex", "e2ewarp_"));
		assertEquals("red [set, spawn]", typing("Steve", "e2ewarp_"));
		server.run("robot Alex use e2ehome tp Steve");
		assertEquals(List.of("Alex heard Use /e2ehome set <name>."), loggedBy("Robot", server.run("robot Alex heard")));
		assertEquals(List.of("set b\u00e9d"), loggedBy("Typed", server.run("robot Alex use e2ehome set b\u00e9d")));
		server.run("deop Steve");
		server.run("robot Steve leave");
		server.run("robot Alex leave");
		for (String name : List.of("Typed", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Typed");
		server.run("script reload Robot");
		assertFalse(String.join("\n", server.run("help e2ehome")).contains("Your homes"));
	}

	/** Whether their game shows it in red, and what's suggested. A _ at the end is a space. */
	private static String typing(String name, String line) {
		server.send("robot " + name + " types " + line);
		return after(line + ": ", server.waitFor(name + " types "));
	}

	/** PlaceholderAPI is on this server. */
	@Test
	@Order(90)
	void placeholdersWork() throws IOException {
		loadRobot();
		load("Filled", """
				import me.clip.placeholderapi.PlaceholderAPI;
				import me.clip.placeholderapi.expansion.PlaceholderExpansion;

				public class Filled extends Script {
					private final Colors other = new Colors();

					@Override
					public void load() {
						other.register();
						placeholder("coins", player -> "<gold>" + vars.of(player).getInt("coins"));
						playerCommand("e2efill", (player, args) -> {
							vars.of(player).set("coins", player.getName().length());
							send(player, "%script_coins% %e2e_name% %e2e_unknown% %nobody_knows%");
							send(player, escape("%e2e_name%"));
							broadcast("everyone sees %e2e_name%");
							sidebar(player, "%e2e_name%", "%script_coins%");
							log(PlaceholderAPI.setPlaceholders(player, "others see %script_coins%").replace('\u00a7', '&'));
						});
						command("e2etop", (sender, args) -> {
							for (TopPlayer top : vars.top("coins", 5)) log(top.place() + " " + top.name() + " " + top.value());
							vars.delete("coins");
						});
					}

					@Override
					public void unload() {
						other.unregister();
					}
				}

				/** Another plugin's. */
				class Colors extends PlaceholderExpansion {
					@Override
					public String getIdentifier() { return "e2e"; }

					@Override
					public String getAuthor() { return "someone"; }

					@Override
					public String getVersion() { return "1"; }

					@Override
					public String onRequest(OfflinePlayer player, String name) {
						return name.equals("name") ? "&c<b>" + player.getName() + "<click:run_command:/x>" : null;
					}
				}
				""");
		server.run("robot Steve join");
		server.run("robot Alexander join");
		server.run("robot Steve heard");
		server.run("robot Alexander heard");
		List<String> said = server.run("robot Steve use e2efill");
		assertEquals(List.of("others see &65"), loggedBy("Filled", said));
		assertHas(said, "everyone sees %e2e_name%");
		assertEquals("nothing | Steve<click:run_command:/x>: 5 | 3", steveSees());
		assertEquals(List.of("Steve heard 5 Steve<click:run_command:/x> %e2e_unknown% %nobody_knows%", "Steve heard %e2e_name%",
				"Steve heard everyone sees Steve<click:run_command:/x>"), loggedBy("Robot", server.run("robot Steve heard")));
		assertEquals(List.of("Alexander heard everyone sees Alexander<click:run_command:/x>"), loggedBy("Robot", server.run("robot Alexander heard")));
		server.run("robot Alexander use e2efill");
		server.run("robot Steve leave");
		server.run("robot Alexander leave");
		assertEquals(List.of("1 Alexander 9", "2 Steve 5"), loggedBy("Filled", server.run("e2etop")));
		for (String name : List.of("Filled", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Filled");
		server.run("script reload Robot");
	}

	@Test
	@Order(91)
	void textShowsOnTheScreen() throws IOException {
		loadRobot();
		load("Screen", """
				public class Screen extends Script {
					@Override
					public void load() {
						playerCommand("e2etitle", (player, args) -> {
							title(player, "<gold>Big", "<gray>small");
							title(player, "<red>3", "", seconds(1));
							actionBar(player, "<gray>low");
						});
						playerCommand("e2ebar", (player, args) -> {
							bossBar(player, "<red>Raid", 0.5);
							bossBar(player, "<red>Raid", 0.25, BossBar.Color.RED);
							bossBar(player, "Won", 0.25, BossBar.Color.RED);
						});
						playerCommand("e2etab", (player, args) -> tabList(player, "<gold>Above", "Below %player_name%"));
						playerCommand("e2etoast", (player, args) -> {
							toast(player, Material.DIAMOND, "<aqua>You're rich");
							toast(player, item(Material.NETHER_STAR, "<red>Star", "<gray>It shines"), "Won", AdvancementDisplay.Frame.CHALLENGE);
						});
						playerCommand("e2ebook", (player, args) -> book(player, "<red>One", "Two"));
						playerCommand("e2emelody", (player, args) -> {
							melody(player, "f#3 - f#4+f#5", ticks(1));
							melody(player.getLocation(), "c5", ticks(1), Sound.BLOCK_NOTE_BLOCK_BELL);
						});
						playerCommand("e2esounds", (player, args) -> {
							sound(player, Sound.BLOCK_ANVIL_LAND, 0.5, 2);
							sound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP);
							effect(player, PotionEffectType.SPEED, seconds(30), 2);
							effect(player, PotionEffectType.LUCK);
							for (PotionEffect one : player.getActivePotionEffects()) {
								log(one.getType().getKey().getKey() + " " + one.getDuration() + " " + one.getAmplifier() + " " + one.isAmbient());
							}
						});
					}
				}
				""");
		server.run("robot Steve join");
		server.run("robot Steve shown");
		server.run("robot Steve use e2etitle");
		assertEquals(List.of("for 10+70+20", "subtitle small", "title Big", "for 0+20+10", "subtitle ", "title 3", "action bar low"), steveShown());
		server.run("robot Steve use e2ebar");
		assertEquals(List.of("boss bar Raid 0.5 WHITE", "boss bar 0.25", "boss bar RED", "boss bar Won"), steveShown());
		server.run("robot Steve use e2etab");
		assertEquals(List.of("tab list Above|Below %player_name%"), steveShown());
		server.run("robot Steve use e2etoast");
		assertEquals(List.of("toast You're rich minecraft:diamond task", "no advancement", "toast Won minecraft:nether_star challenge", "no advancement"), steveShown());
		server.run("robot Steve use e2ebook");
		assertEquals(List.of("book [One, Two]"), steveShown());
		assertEquals(List.of("luck -1 0 false", "speed 600 1 false"), loggedBy("Screen", server.run("robot Steve use e2esounds")).stream().sorted().toList());
		assertEquals(List.of("Steve sounds minecraft:block.anvil.land 0.5 2.0 with me", "Steve sounds minecraft:entity.player.levelup 1.0 1.0"),
				loggedBy("Robot", server.run("robot Steve sounds")));
		server.run("robot Steve use e2emelody");
		server.send("robot Steve wait");
		server.waitFor("Steve waited");
		server.send("robot Steve wait");
		server.waitFor("Steve waited");
		assertEquals(List.of("harp 1.0 0.5 with me", "bell 1.0 1.4142135", "harp 1.0 1.0 with me", "harp 1.0 2.0 with me"),
				loggedBy("Robot", server.run("robot Steve sounds")).stream().map(line -> line.replace("Steve sounds minecraft:block.note_block.", "")).toList());
		server.run("effect clear Steve");
		server.run("script disable Screen");
		assertEquals(List.of("tab list |", "no boss bar"), steveShown());
		server.run("robot Steve leave");
		for (String name : List.of("-Screen", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Robot");
	}

	private static List<String> steveShown() {
		return loggedBy("Robot", server.run("robot Steve shown")).stream().map(line -> line.replace("Steve shown ", "")).toList();
	}

	@Test
	@Order(92)
	void scriptsHaveTheirOwnAdvancements() throws IOException {
		loadRobot();
		load("Quests", """
				public class Quests extends Script {
					@Override
					public void load() {
						ScriptAdvancement start = customAdvancement("start", Material.MAP, "<gold>Quests", "Do them all").needs(0).background(Material.BASALT);
						ScriptAdvancement miner = customAdvancement("miner", Material.IRON_PICKAXE, "Miner", "Break 100 stones").after(start).needs(100)
								.onDone(player -> log(player.getName() + " is a miner"));
						customAdvancement("rich", item(Material.EMERALD, "<green>Money"), "Rich", "Have a million").after(start).needs(1_000_000)
								.frame(AdvancementDisplay.Frame.GOAL);
						customAdvancement("secret", Material.ENDER_EYE, "Secret", "Find the cave").after(miner)
								.frame(AdvancementDisplay.Frame.CHALLENGE).hidden().quiet();
						customAdvancement("walker", Material.LEATHER_BOOTS, "Walker", "Walk 10000 blocks").needs(10_000);
						on(PlayerJoinEvent.class, event -> customAdvancement("rich").set(event.getPlayer(), 250_000));
						playerCommand("e2emine", "<stones:number>", (player, args) -> {
							miner.add(player, args.number("stones"));
							customAdvancement("walker").add(player, 777);
						});
					}
				}
				""");
		server.run("robot Steve join");
		List<String> asNew = List.of("Quests minecraft:map task done at 0.0 0.5 on minecraft:block/basalt_side",
				"Miner minecraft:iron_pickaxe task 0/100 after start at 1.0 0.0", "Rich minecraft:emerald goal 25/100 after start at 1.0 1.0",
				"Walker minecraft:leather_boots task 0/10000 at 0.0 0.0 on minecraft:gui/advancements/backgrounds/stone");
		assertEquals(asNew, steveAdvancements());
		steveShown();
		server.run("robot Steve heard");
		server.run("robot Steve use e2emine 3");
		List<String> after3 = asNew.stream().map(line -> line.replace("0/100 ", "3/100 ").replace("0/10000", "777/10000")).toList();
		assertEquals(after3, steveAdvancements());
		assertEquals(List.of(), steveShown());

		// It's the same after a reload of the script or the server, and in the next game.
		server.run("script reload Quests");
		assertEquals(after3, steveAdvancements());
		server.send("minecraft:reload");
		waitUntil(() -> steveShown().contains("all advancements gone"));
		assertEquals(after3, steveAdvancements());
		server.run("robot Steve leave");
		server.run("robot Steve join");
		assertEquals(after3, steveAdvancements());
		steveShown();
		server.run("robot Steve heard");

		assertHas(server.run("script advancement miner Steve"), "Steve has miner now.");
		assertHas(server.run("script advancement secret Steve"), "Steve has secret now.");
		List<String> done = steveAdvancements();
		assertEquals("Miner minecraft:iron_pickaxe task done after start at 1.0 0.0", done.get(1));
		assertTrue(done.contains("Secret minecraft:ender_eye challenge done after miner at 2.0 0.0"), done.toString());
		assertEquals(List.of("toast Miner minecraft:iron_pickaxe task", "toast Secret minecraft:ender_eye challenge"), steveShown());
		assertEquals(List.of("Steve heard Steve has made the advancement [Miner]"), loggedBy("Robot", server.run("robot Steve heard")));
		assertHas(server.run("script advancement secret Steve"), "Steve doesn't have secret any more.");
		assertEquals(done.stream().filter(line -> !line.startsWith("Secret")).toList(), steveAdvancements());
		server.run("script disable Quests");
		assertEquals(List.of(), steveAdvancements());
		server.run("robot Steve leave");
		for (String name : List.of("-Quests", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Robot");
	}

	private static List<String> steveAdvancements() {
		server.send("robot Steve wait");
		server.waitFor("Steve waited");
		return loggedBy("Robot", server.run("robot Steve advancements")).stream().map(line -> line.replace("Steve advancements ", "")).toList();
	}

	@Test
	@Order(92)
	void recipesWork() throws IOException {
		loadRobot();
		load("Crafts", """
				public class Crafts extends Script {
					private final ItemStack gem = item(Material.DIAMOND, "<aqua>Gem");

					@Override
					public void load() {
						recipe(gem, "GG", "G ").with('G', Material.GLASS, Material.TINTED_GLASS);
						recipe(ItemStack.of(Material.BEACON), "P", "X").with('P', Tag.PLANKS).with('X', gem);
						recipe(ItemStack.of(Material.LEAD, 2), Material.LEATHER, Material.STRING);
						recipe(ItemStack.of(Material.BELL), gem, gem);
						furnaceRecipe(ItemStack.of(Material.COAL), Material.ROTTEN_FLESH);
						furnaceRecipe(ItemStack.of(Material.COAL), gem);
						later(1, () -> {
							for (Player player : players()) {
								log(player.getDiscoveredRecipes().stream().filter(key -> key.namespace().equals("script.java"))
										.map(NamespacedKey::getKey).sorted().toList());
							}
						});
					}
				}
				""");
		// It stays loaded while the other one is away.
		load("Tries", """
				import org.bukkit.inventory.FurnaceRecipe;

				public class Tries extends Script {
					private final ItemStack gem = item(Material.DIAMOND, "<aqua>Gem");
					private final ItemStack glass = ItemStack.of(Material.GLASS);

					@Override
					public void load() {
						command("e2etoomany", (sender, args) -> recipe(ItemStack.of(Material.SADDLE, 2), Material.STRING));
						command("e2ecraft", (sender, args) -> {
							ItemStack diamond = ItemStack.of(Material.DIAMOND);
							log(String.join(" ", craft(glass, ItemStack.of(Material.TINTED_GLASS), null, glass), craft(glass, null, null, glass),
									craft(ItemStack.of(Material.CHERRY_PLANKS), null, null, gem), craft(ItemStack.of(Material.OAK_PLANKS), null, null, diamond),
									craft(null, ItemStack.of(Material.STRING), ItemStack.of(Material.LEATHER)), craft(gem, null, null, null, gem),
									craft(gem, diamond)));
							log(Bukkit.getRecipesFor(ItemStack.of(Material.COAL)).stream()
									.filter(recipe -> recipe instanceof FurnaceRecipe furnace && (furnace.getInputChoice().test(gem)
											|| furnace.getInputChoice().test(ItemStack.of(Material.ROTTEN_FLESH)))).count());
						});
					}

					private String craft(ItemStack... items) {
						ItemStack[] grid = Arrays.copyOf(items, 9);
						ItemStack result = Bukkit.craftItem(grid, world("world"));
						return result.isEmpty() ? "nothing" : result.getAmount() + "" + result.getType();
					}
				}
				""");
		server.run("robot Steve join");
		server.send("script reload Crafts");
		server.waitFor("[Crafts] [crafts/beacon, crafts/bell, crafts/coal, crafts/coal_2, crafts/diamond, crafts/lead]");
		List<String> all = List.of("1DIAMOND nothing 1BEACON nothing 2LEAD 1BELL nothing", "2");
		assertEquals(all, loggedBy("Tries", server.run("e2ecraft")));
		server.send("e2etoomany");
		server.waitFor("Error in Tries.java line 9 (recipe): IllegalStateException: This recipe doesn't work: Only 1 SADDLE fits in one place.");
		server.send("minecraft:reload");
		server.waitFor("Reloading!");
		server.run("say wait");
		assertEquals(all, loggedBy("Tries", server.run("e2ecraft")));
		server.run("script disable Crafts");
		assertEquals(List.of("nothing nothing nothing nothing nothing nothing nothing", "0"), loggedBy("Tries", server.run("e2ecraft")));
		server.run("robot Steve leave");
		for (String name : List.of("-Crafts", "Tries", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Tries");
		server.run("script reload Robot");
	}

	@Test
	@Order(93)
	void customItemsWork() throws IOException {
		loadRobot();
		load("Wands", """
				public class Wands extends Script {
					@Override
					public void load() {
						customItem("wand", item(Material.APPLE, "<gold>Wand"))
								.onRightClick((player, event) -> log("right " + event.getHand() + " " + event.getAction()))
								.onLeftClick(player -> log("left"))
								.cooldown(seconds(3));
						customItem("sword", ItemStack.of(Material.IRON_SWORD)).onHit((player, target, event) -> {
							event.setDamage(1000);
							target.damage(1, player);
						});
						customItem("hammer", ItemStack.of(Material.IRON_PICKAXE)).onBreak((player, block) -> {
							log("broke " + block.getType());
							player.breakBlock(block.getRelative(BlockFace.DOWN));
						});
						customItem("egg", ItemStack.of(Material.SNOWBALL, 16)).onShoot((player, shot) -> log("threw " + shot.getType()))
								.onLand((player, shot) -> log("landed " + shot.getType()));
						customItem("gem", item(Material.DIAMOND, "<aqua>Gem"));
						recipe(ItemStack.of(Material.BEACON), customItem("gem").item());

						playerCommand("e2ehold <what>", (player, args) -> player.getInventory().setItemInMainHand(customItem(args[0]).item()));
						playerCommand("e2eme", (player, args) -> log(player.getInventory().getItemInMainHand().getAmount() + " " + player.getFoodLevel()));
						playerCommand("e2ehit", (player, args) -> {
							Cow cow = player.getWorld().spawn(player.getLocation(), Cow.class);
							player.attack(cow);
							log("dead " + cow.isDead());
						});
						playerCommand("e2ebreak", (player, args) -> {
							Block block = player.getLocation().add(0, 20, 0).getBlock();
							Block below = block.getRelative(BlockFace.DOWN);
							for (Block each : List.of(block, below, below.getRelative(BlockFace.DOWN))) each.setType(Material.STONE);
							player.breakBlock(block);
							log(below.getType() + " " + below.getRelative(BlockFace.DOWN).getType());
						});
						playerCommand("e2ecraftgem", (player, args) -> {
							for (int amount : List.of(1, 9)) {
								for (ItemStack item : List.of(ItemStack.of(Material.DIAMOND), customItem("gem").item())) {
									ItemStack[] grid = new ItemStack[9];
									Arrays.fill(grid, 0, amount, item);
									log(amount + " " + Bukkit.craftItem(grid, player.getWorld(), player).getType());
								}
							}
						});
					}
				}
				""");
		server.run("robot Steve join");
		server.run("robot Steve use e2ehold wand");
		server.run("robot Steve shown");
		assertEquals(List.of("right HAND RIGHT_CLICK_AIR"), loggedBy("Wands", server.run("robot Steve press right")));
		assertEquals(List.of(), loggedBy("Wands", server.run("robot Steve press right")));
		assertEquals(List.of("cooldown script.java:item/wand 60"), steveShown());
		assertEquals(List.of("1 20"), loggedBy("Wands", server.run("robot Steve use e2eme")));
		server.run("robot Steve leave");
		server.run("robot Steve join");
		String left = steveShown().stream().filter(line -> line.startsWith("cooldown")).findFirst().orElse("nothing");
		assertTrue(left.matches("cooldown script\\.java:item/wand [1-5]\\d"), left);
		server.send("script run later(60, () -> log(\"over\"))");
		server.waitFor("[run] over");
		// A new robot has nothing with it.
		server.run("robot Steve use e2ehold wand");
		assertEquals(List.of("left"), loggedBy("Wands", server.run("robot Steve press left")));

		server.run("robot Steve use e2ehold sword");
		assertEquals(List.of("dead true"), loggedBy("Wands", server.run("robot Steve use e2ehit")));
		server.run("robot Steve use e2ehold hammer");
		assertEquals(List.of("broke STONE", "AIR STONE"), loggedBy("Wands", server.run("robot Steve use e2ebreak")));
		server.run("robot Steve use e2ehold egg");
		assertEquals(List.of("threw SNOWBALL"), loggedBy("Wands", server.run("robot Steve press right")));
		server.waitFor("[Wands] landed SNOWBALL");
		assertEquals(List.of("1 AIR", "1 BEACON", "9 DIAMOND_BLOCK", "9 AIR"), loggedBy("Wands", server.run("robot Steve use e2ecraftgem")));

		server.run("robot Steve leave");
		for (String name : List.of("Wands", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Wands");
		server.run("script reload Robot");
	}

	@Test
	@Order(93)
	void enchantmentsWork() throws IOException {
		loadRobot();
		load("Spells", """
				public class Spells extends Script {
					private static String lore(ItemStack item) {
						return item.lore() == null ? "nothing" : item.lore().stream().map(line -> plain(line)).collect(Collectors.joining(", "));
					}

					@Override
					public void load() {
						ScriptEnchant fire = customEnchant("fire", "<red>Fire", 3).onlyFor(Tag.ITEMS_SWORDS).inTable(100)
								.onHit((player, target, level, event) -> event.setDamage(1000))
								.onKill((player, target, level) -> log("killed " + target.getType() + " with " + level));
						ScriptEnchant ice = customEnchant("ice", "Ice", 1).onLand((player, shot, level) -> log("landed " + shot.getType()))
								.every(10, (player, level) -> player.setLevel(33));

						playerCommand("e2eget", (player, args) -> {
							player.getInventory().clear();
							player.setLevel(30);
							player.give(ItemStack.of(Material.DIAMOND_SWORD), fire.book(1), fire.book(1), ice.book(1), ItemStack.of(Material.LAPIS_LAZULI, 9));
						});
						playerCommand("e2eopen <what>", (player, args) -> {
							switch (args[0]) {
								case "anvil" -> player.openAnvil(player.getLocation(), true);
								case "table" -> player.openEnchanting(player.getLocation(), true);
								default -> player.openGrindstone(player.getLocation(), true);
							}
						});
						playerCommand("e2einfo", (player, args) -> {
							ItemStack hand = player.getInventory().getItemInMainHand();
							log(hand.getType() + " fire " + fire.level(hand) + ", " + lore(hand) + ", glows "
									+ (hand.hasItemMeta() && hand.getItemMeta().hasEnchantmentGlintOverride()) + ", level " + player.getLevel());
						});
						playerCommand("e2ehit", (player, args) -> player.attack(player.getWorld().spawn(player.getLocation(), Cow.class)));
						playerCommand("e2ehold", (player, args) -> player.getInventory().setItemInMainHand(ice.add(ItemStack.of(Material.SNOWBALL), 1)));
						playerCommand("e2eboots <where>", (player, args) -> {
							player.setLevel(1);
							player.getInventory().clear();
							ItemStack boots = ice.add(item(Material.IRON_BOOTS, "Boots", "Old"), 1);
							if (args[0].equals("on")) player.getInventory().setBoots(boots);
							else player.getInventory().setItemInMainHand(boots);
						});
					}
				}
				""");
		server.run("robot Steve join");
		server.run("robot Steve use e2eget");
		server.run("script enchant fire 2 Steve");
		assertEquals(List.of("DIAMOND_SWORD fire 2, Fire II, glows true, level 30"), loggedBy("Spells", server.run("robot Steve use e2einfo")));
		assertEquals(List.of("killed COW with 2"), loggedBy("Spells", server.run("robot Steve use e2ehit")));

		// The sword and then a book go into the anvil. The hotbar starts at 30.
		server.run("robot Steve use e2eopen anvil");
		server.run("robot Steve click 30 shift");
		server.run("robot Steve click 31 shift");
		server.run("robot Steve click 2 shift");
		server.run("robot Steve press escape");
		assertEquals(List.of("DIAMOND_SWORD fire 2, Fire II, glows true, level 30"), loggedBy("Spells", server.run("robot Steve use e2einfo")));
		// Two books of level 1 make one of level 2, and with that the sword gets level 3.
		server.run("robot Steve use e2eopen anvil");
		for (int slot : List.of(31, 32, 2)) server.run("robot Steve click " + slot + " shift");
		server.run("robot Steve press escape");
		server.run("robot Steve use e2eopen anvil");
		// What comes out of the anvil goes to the last free place of the hotbar.
		for (int slot : List.of(30, 38, 2)) server.run("robot Steve click " + slot + " shift");
		server.run("robot Steve click 38 key0");
		server.run("robot Steve press escape");
		assertEquals(List.of("DIAMOND_SWORD fire 3, Fire III, glows true, level 20"), loggedBy("Spells", server.run("robot Steve use e2einfo")));

		server.run("robot Steve use e2eopen grindstone");
		for (String click : List.of("30 shift", "2 left", "30 left")) server.run("robot Steve click " + click);
		server.run("robot Steve press escape");
		assertEquals(List.of("DIAMOND_SWORD fire 0, nothing, glows false, level 20"), loggedBy("Spells", server.run("robot Steve use e2einfo")));

		// The item goes in the first place, and the lapis in the second. The hotbar starts at 29.
		server.run("robot Steve use e2eopen table");
		server.run("robot Steve click 29 shift");
		server.run("robot Steve click 33 shift");
		server.run("robot Steve press 0");
		server.run("robot Steve click 0 left");
		server.run("robot Steve click 29 left");
		server.run("robot Steve press escape");
		assertEquals(List.of("DIAMOND_SWORD fire 1, Fire I, glows true, level 19"), loggedBy("Spells", server.run("robot Steve use e2einfo")));

		server.run("robot Steve use e2ehold");
		server.send("robot Steve press right");
		server.waitFor("[Spells] landed SNOWBALL");
		server.run("robot Steve use e2eboots off");
		server.send("script run later(25, () -> log(\"over\"))");
		server.waitFor("[run] over");
		assertEquals(List.of("IRON_BOOTS fire 0, Ice, Old, glows true, level 1"), loggedBy("Spells", server.run("robot Steve use e2einfo")));
		server.run("robot Steve use e2eboots on");
		waitUntil(() -> loggedBy("Spells", server.run("robot Steve use e2einfo")).getFirst().endsWith("level 33"));

		server.run("robot Steve leave");
		for (String name : List.of("Spells", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	@Test
	@Order(94)
	void questionsAndLongMenusWork() throws IOException {
		loadRobot();
		load("Asks", """
				public class Asks extends Script {
					@Override
					public void load() {
						playerCommand("e2eask", (player, args) -> ask(player, "<yellow>Pet?", pet -> log("pet " + pet + " " + Bukkit.isPrimaryThread())));
						playerCommand("e2eform", (player, args) -> form("<gold>Report").line("Tell us, %player_name%").text("who", "Who?", "me")
								.longText("why", "Why?").checkbox("again", "Again").choice("kind", "What?", "<red>Cheating", "Spam").slider("times", "Often?", 1, 10)
								.button("Send", (user, answers) -> log(user.getName() + ": " + answers + " " + Bukkit.isPrimaryThread()))
								.button("Cancel", user -> log("no")).open(player));
						playerCommand("e2esure", (player, args) -> confirm(player, "Sure?", user -> log("sure")));
						playerCommand("e2elist", (player, args) -> {
							menu("List", 2).list(IntStream.range(0, 25).boxed().toList(), i -> item(Material.PAPER, "" + i), (user, i) -> log("chose " + i))
									.onClose(user -> log("closed")).open(player);
						});
						playerCommand("e2ehead", (player, args) -> log(head(player, "<gold>Me").getItemMeta() instanceof SkullMeta skull
								&& skull.getOwningPlayer().getName().equals("Steve")));
					}
				}
				""");
		server.run("robot Steve join");
		server.run("robot Steve heard");
		server.run("robot Steve use e2eask");
		assertEquals("Pet?", steveHeard());
		server.send("robot Steve say <red>Rex");
		server.waitFor("[Asks] pet <red>Rex true");
		server.send("robot Steve say hello");
		server.waitFor("<Steve> hello");
		assertFalse(String.join("\n", server.allLines()).contains("<Steve> <red>Rex"));

		server.run("robot Steve shown");
		server.run("robot Steve use e2eform");
		assertEquals(List.of("form Report | Tell us, %player_name% | who TextInput, why TextInput, again BooleanInput, kind SingleOptionInput,"
				+ " times NumberRangeInput | Send, Cancel"), steveShown());
		server.send("robot Steve fill 0 who=Alex why=x again=true kind=Spam times=7");
		server.waitFor("[Asks] Steve: who=Alex why=x again=true kind=Spam times=7 true");
		server.run("robot Steve use e2esure");
		server.run("robot Steve fill 1");
		server.run("robot Steve use e2esure");
		server.send("robot Steve fill 0");
		server.waitFor("[Asks] sure");

		server.run("robot Steve use e2elist");
		server.send("robot Steve click 8 left");
		server.waitFor("[Asks] chose 8");
		steveClicksNext(17);
		server.send("robot Steve click 0 left");
		server.waitFor("[Asks] chose 9");
		steveClicksNext(17);
		server.send("robot Steve click 6 left");
		server.waitFor("[Asks] chose 24");
		steveClicksNext(9);
		server.send("robot Steve click 6 left");
		server.waitFor("[Asks] chose 15");
		assertEquals("List | 0", steveSees());
		server.send("robot Steve press escape");
		server.waitFor("[Asks] closed");
		assertEquals(List.of("true"), loggedBy("Asks", server.run("robot Steve use e2ehead")));
		server.run("robot Steve use e2elist");
		assertEquals(List.of("closed"), loggedBy("Asks", server.run("robot Steve leave")));

		server.run("robot Steve join");
		server.run("robot Steve use e2eform");
		server.run("robot Steve shown");
		server.run("script disable Asks");
		assertEquals(List.of("no form"), steveShown());
		assertEquals(1, loggedBy("Asks", server.allLines()).stream().filter("sure"::equals).count());
		server.run("robot Steve leave");
		for (String name : List.of("-Asks", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Robot");
	}

	@Test
	@Order(94)
	void scriptsCanBeChangedInTheGame() throws IOException {
		loadRobot();
		load("Rights", """
				public class Rights extends Script {
					@Override
					public void load() {
						on(PlayerJoinEvent.class, event -> permissions(event.getPlayer(), "script.admin", "script.run"));
					}
				}
				""");
		load("Talk", """
				public class Talk extends Script {
					@Override
					public void load() {
						command("e2etalk", (sender, args) -> log("Hi"));
					}
				}
				""");
		server.run("robot Steve join");
		steveShown();
		server.run("robot Steve use script edit talk");
		assertEquals(List.of("form Talk.java |  | code TextInput | Save"), steveShown());
		heard("Steve");
		server.run("robot Steve edit 0 Hi->Bye");
		waitUntil(() -> heard("Steve").stream().anyMatch(message -> message.startsWith("Reloaded Talk in ")));
		assertEquals(List.of("no form"), steveShown());
		assertEquals(List.of("Bye"), loggedBy("Talk", server.run("e2etalk")));
		assertTrue(Files.readString(scripts.resolve("Talk.java")).contains("\t\tcommand(\"e2etalk\", (sender, args) -> log(\"Bye\"));\n"));

		// It comes back with what's wrong.
		server.run("robot Steve use script edit Talk");
		steveShown();
		server.run("robot Steve edit 0 log(\"Bye\"))->log(\"Bye\")");
		server.waitFor("Talk.java line 4: ')' or ',' expected. The ( of command is still open.");
		List<String> shown = new ArrayList<>();
		waitUntil(() -> shown.addAll(steveShown()) && !shown.isEmpty());
		assertEquals(List.of("form Talk.java | Talk.java line 4: ')' or ',' expected. The ( of command is still open. (the old version is running) | code TextInput | Save, Old versions"), shown);
		assertEquals(List.of("Bye"), loggedBy("Talk", server.run("e2etalk")));

		// Escape asks first when something changed.
		server.run("robot Steve edit escape log(\"Bye\")->log(\"Bye\"))");
		assertEquals(List.of("form Save Talk? | You changed something in it. |  | Save, Don't save"), steveShown());
		server.run("robot Steve fill escape");
		assertEquals(1, steveShown().size());
		server.run("robot Steve edit escape");
		steveShown();
		server.run("robot Steve fill 0");
		waitUntil(() -> steveShown().contains("no form"));
		assertEquals(List.of("Bye"), loggedBy("Talk", server.run("e2etalk")));

		// As much as fits in the window also gets to the server.
		server.run("robot Steve use script edit Talk");
		steveShown();
		server.run("robot Steve edit 0 full");
		waitUntil(() -> steveShown().contains("no form"));
		String longest = Files.readString(scripts.resolve("Talk.java"));
		assertTrue(longest.length() > 14_900 && longest.endsWith("x"), longest.length() + " letters");
		server.run("robot Steve use script edit Talk");
		assertEquals(List.of("form Talk.java, lines 1 to 6 of 7 |  | code TextInput | Save, Line 7, Old versions"), steveShown());
		server.run("robot Steve edit 2");
		String old = steveShown().getFirst();
		assertTrue(old.matches("form Talk, before it was saved at \\|  \\|  \\| \\d+ [A-Z][a-z]+ \\d\\d:\\d\\d(, .+)*"), old);
		int versions = old.substring(old.lastIndexOf('|')).split(", ").length;
		server.run("robot Steve fill " + (versions - 1));
		assertTrue(steveShown().getFirst().startsWith("form Talk.java | This is how it was before "));
		server.run("robot Steve edit 0 Hi->Hi again");
		waitUntil(() -> steveShown().contains("no form"));
		assertEquals(List.of("Hi again"), loggedBy("Talk", server.run("e2etalk")));

		// Settings are files too, and a mistake in them isn't saved.
		load("Goal", """
				public class Goal extends Script {
					private final int goal = setting("goal", 10);

					@Override
					public void load() {
						command("e2egoal", (sender, args) -> log("goal " + goal));
					}
				}
				""");
		server.run("robot Steve use script edit settings/goal");
		assertEquals(List.of("form settings/Goal.yml |  | code TextInput | Save"), steveShown());
		server.run("robot Steve edit 0 goal: 10->goal: [");
		String wrong = steveShown().getFirst();
		assertTrue(wrong.startsWith("form settings/Goal.yml | It isn't saved: line "), wrong);
		server.run("robot Steve edit 0 goal: [->goal: 25");
		waitUntil(() -> steveShown().contains("no form"));
		assertEquals(List.of("goal 25"), loggedBy("Goal", server.run("e2egoal")));
		server.run("robot Steve use script edit texts.yml");
		String texts = steveShown().getFirst();
		assertTrue(texts.startsWith("form texts.yml"), texts);
		server.run("robot Steve edit escape");
		assertEquals(List.of("no form"), steveShown());

		// Each setting also has a place of its own.
		load("Options", """
				public class Options extends Script {
					private enum Look { PLAIN, GOLDEN }
					private record Kit(String name, int price) {}

					private final int goal = setting("goal", 10, "How many points you need");
					private final boolean open = setting("open", true);
					private final Look look = setting("look", Look.PLAIN);
					private final List<Material> blocks = setting("blocks", List.of(Material.STONE, Material.DIRT));
					private final Kit kit = setting("kit", new Kit("Start", 5));

					@Override
					public void load() {
						command("e2eoptions", (sender, args) -> log(goal + " " + open + " " + look + " " + blocks + " " + kit.price()));
					}
				}
				""");
		server.run("robot Steve use script settings options");
		String fields = " | s0 TextInput, s1 BooleanInput, s2 SingleOptionInput, s3 TextInput | Save, Open the file, Close";
		assertEquals(List.of("form Settings of Options | Only the file has kit." + fields), steveShown());
		server.run("robot Steve fill 0 s0=many s1=false");
		List<String> mistake = steveShown();
		assertEquals(1, mistake.size());
		assertTrue(mistake.getFirst().startsWith("form Settings of Options | 'goal' in settings/Options.yml is \"many\", and that isn't a number."), mistake.getFirst());
		heard("Steve");
		server.run("robot Steve fill 0 s0=25");
		waitUntil(() -> heard("Steve").stream().anyMatch(message -> message.startsWith("Reloaded Options in ")));
		assertEquals(List.of("no form"), steveShown());
		assertEquals(List.of("25 false PLAIN [STONE, DIRT] 5"), loggedBy("Options", server.run("e2eoptions")));
		server.run("robot Steve use script settings options");
		steveShown();
		server.run("robot Steve fill 0 s2=GOLDEN s3=sand");
		waitUntil(() -> heard("Steve").stream().anyMatch(message -> message.startsWith("Reloaded Options in ")));
		assertEquals(List.of("25 false GOLDEN [SAND] 5"), loggedBy("Options", server.run("e2eoptions")));

		server.run("robot Steve leave");
		Files.delete(scripts.resolveSibling("settings/Goal.yml"));
		Files.delete(scripts.resolveSibling("settings/Options.yml"));
		for (String name : List.of("Options", "Goal", "Talk", "Rights", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Options");
		server.run("script reload Goal");
		server.run("script reload Talk");
		server.run("script reload Rights");
		server.run("script reload Robot");
	}

	@Test
	@Order(94)
	void scriptsComeFromWebsites() throws IOException {
		try (TestWebsite website = new TestWebsite()) {
			website.page("/raw/Gift", """
					public class Gift extends Script {
						@Override
						public void load() {
							command("e2egift", (sender, args) -> log("a gift"));
						}
					}
					""");
			server.send("script get " + website.address("/raw/Gift"));
			server.waitFor("read it before you turn it on with /script enable Gift.");
			server.send("script get " + website.address("/raw/Nothing"));
			server.waitFor("127.0.0.1 answers with error 404: there's nothing at this address.");

			ByteArrayOutputStream ruby = new ByteArrayOutputStream();
			ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB), "png", ruby);
			website.page("/4711", ruby.toByteArray());
			server.send("script get " + website.address("/4711") + " gems/ruby");
			String code = "texture(item(Material.PAPER, \"ruby\"), \"gems/ruby.png\")";
			server.waitFor("In a script: " + code);
			server.send("script run " + code + ".getItemMeta().getItemModel()");
			server.waitFor("script.java:flat/gems/ruby");
		}
		Files.delete(scripts.resolveSibling("pack/gems/ruby.png"));
		Files.delete(scripts.resolveSibling("pack/gems"));
		assertTrue(Files.exists(scripts.resolve("-Gift.java")));
		assertUnknown("e2egift");
		server.send("script enable Gift");
		server.waitFor("Enabled Gift in ");
		assertEquals(List.of("a gift"), loggedBy("Gift", server.run("e2egift")));
		Files.delete(scripts.resolve("Gift.java"));
		server.run("script reload Gift");
	}

	@Test
	@Order(95)
	void areasWork() throws IOException {
		loadRobot();
		load("Arenas", """
				public class Arenas extends Script {
					private final World world = world("world");

					@Override
					public void load() {
						Area arena = area(world, 0, 100, 0, 4, 103, 4).protect("my.build")
								.onEnter(player -> log(player.getName() + " in")).onLeave(player -> log(player.getName() + " out"));
						playerCommand("e2ego <x> <y> <z>", (player, args) -> player.teleport(new Location(world,
								Double.parseDouble(args[0]), Double.parseDouble(args[1]), Double.parseDouble(args[2]))));
						playerCommand("e2earena", (player, args) -> {
							Block chest = world.getBlockAt(2, 100, 2);
							player.setInvulnerable(true);
							arena.fill(Material.AIR);
							log("room " + arena.randomSpot());
							area(world, 0, 100, 0, 4, 100, 4).fill(Material.STONE);
							chest.setType(Material.CHEST);
							((org.bukkit.block.Chest) chest.getState()).getBlockInventory().addItem(ItemStack.of(Material.DIAMOND, 5));
							log("room at " + arena.randomSpot().getBlockY());
							log("players " + arena.players().size() + ", entities " + arena.entities().size());

							world.getBlockAt(5, 100, 2).setType(Material.STONE);
							log("broke " + player.breakBlock(chest) + " " + player.breakBlock(world.getBlockAt(5, 100, 2)));
							world.getBlockAt(5, 100, 2).setType(Material.STONE);
							world.createExplosion(new Location(world, 5.5, 102, 2.5), 5);
							log("after the explosion " + arena.blocks().stream().filter(block -> !block.isEmpty()).count()
									+ " " + world.getBlockAt(5, 100, 2).getType());

							arena.save("e2e");
							arena.fill(Material.AIR);
							log("empty " + chest.getType());
							arena.restore("e2e");
							log("restored " + arena.blocks().stream().filter(block -> !block.isEmpty()).count() + " "
									+ ((org.bukkit.block.Chest) chest.getState()).getBlockInventory().getItem(0).getAmount());
							arena.fill(Material.AIR);
							log("next");
							arena.restore("nothing");
						});
					}
				}
				""");
		server.run("robot Steve join");
		server.send("robot Steve use e2ego 2.5 102 2.5");
		server.waitFor("[Arenas] Steve in");
		List<String> output = server.run("robot Steve use e2earena");
		assertEquals(List.of("room null", "room at 101", "players 1, entities 1", "broke false true", "after the explosion 25 AIR", "empty AIR",
				"restored 25 5", "next"), loggedBy("Arenas", output));
		assertHas(output, "No blocks are saved as \"nothing\" yet. Do that first with area.save(\"nothing\").");
		server.send("robot Steve use e2ego 5.1 102 2.5");
		server.waitFor("[Arenas] Steve out");
		server.send("robot Steve use e2ego 4.9 102 2.5");
		server.waitFor("[Arenas] Steve in");
		assertEquals(List.of("Steve out"), loggedBy("Arenas", server.run("robot Steve leave")));
		for (String name : List.of("Arenas", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Arenas");
		server.run("script reload Robot");
	}

	@Test
	@Order(95)
	void areasKeepPlayersSafeOrOut() throws IOException {
		loadRobot();
		load("Zones", """
				public class Zones extends Script {
					private final World world = world("world");

					@Override
					public void load() {
						Location inside = new Location(world, 5.5, 121, 5.5);
						Location outside = new Location(world, 15.5, 121, 5.5);
						area(world, 0, 120, 0, 9, 125, 9).peaceful();
						area(world, 20, 120, 0, 29, 125, 9).onlyFor("my.vip", "<gold>VIPs only").onEnter(player -> log(player.getName() + " in"));
						command("e2ezones", (sender, args) -> {
							for (Location place : List.of(inside, outside)) {
								Zombie zombie = world.spawn(place, Zombie.class, CreatureSpawnEvent.SpawnReason.NATURAL);
								log("zombie " + zombie.isValid());
								zombie.remove();
							}
							Player steve = player("Steve");
							Player bob = player("Bob");
							steve.teleport(inside);
							bob.teleport(outside);
							log(hurt(steve, null) + " " + hurt(steve, bob) + " " + hurt(bob, steve) + " " + hurt(bob, null));
						});
						command("e2epaste", (sender, args) -> {
							Area bricks = area(world, 40, 120, 0, 42, 121, 1);
							bricks.fill(Material.BRICKS);
							bricks.save("e2ehouse");
							Area house = paste("e2ehouse", new Location(world, 50.7, 130.2, -3.1));
							log(house + " " + house.blocks().stream().allMatch(block -> block.getType() == Material.BRICKS) + " " + world.getBlockAt(53, 130, -4).getType());
						});
					}

					boolean hurt(Player player, Entity by) {
						double before = player.getHealth();
						player.setNoDamageTicks(0);
						if (by == null) player.damage(1);
						else player.damage(1, by);
						return player.getHealth() < before;
					}
				}
				""");
		server.run("robot Steve join");
		server.run("robot Bob join");
		server.run("robot Bob wait");
		// Until that part of the world is really there.
		server.run("script run later(15, () -> log(\"loaded\"))");
		server.waitFor("[run] loaded");
		assertEquals(List.of("zombie false", "zombie true", "false false false true"), loggedBy("Zones", server.run("e2ezones")));
		assertEquals(List.of("50 130 -4 to 52 131 -3 in world true AIR"), loggedBy("Zones", server.run("e2epaste")));

		server.run("tp Steve 19.5 121 5 90 10");
		server.run("robot Steve wait");
		server.run("robot Steve wait");
		server.run("robot Steve shown");
		server.run("tp Steve 25 121 5 45 20");
		waitUntil(() -> valueOf("player(\"Steve\").getX()").equals("19.5"));
		assertEquals("45.0 20.0", valueOf("player(\"Steve\").getYaw() + \" \" + player(\"Steve\").getPitch()"));
		assertTrue(steveShown().contains("action bar VIPs only"));
		server.run("op Steve");
		server.send("tp Steve 25 121 5");
		server.waitFor("[Zones] Steve in");
		server.run("deop Steve");
		waitUntil(() -> valueOf("player(\"Steve\").getLocation().distance(world(\"world\").getSpawnLocation()) < 1").equals("true"));
		server.run("robot Steve leave");
		server.run("robot Bob leave");
		for (String name : List.of("Zones", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	@Test
	@Order(95)
	void areasHaveTheirOwnRules() throws IOException {
		loadRobot();
		load("Rules", """
				public class Rules extends Script {
					private final World world = world("world");
					private final Location inside = new Location(world, 5.5, 152, 5.5);

					@Override
					public void load() {
						area(world).noVoid();
						area(world, 0, 150, 0, 9, 160, 9).noVoid(new Location(world, 7.5, 155, 7.5, 90, 0)).noFallDamage().noMobs().onEnter(player -> log("in"));
						command("e2erules", (sender, args) -> {
							for (Location place : List.of(inside, inside.clone().add(20, 0, 0))) {
								List<Boolean> there = new ArrayList<>();
								for (CreatureSpawnEvent.SpawnReason reason : List.of(CreatureSpawnEvent.SpawnReason.NATURAL, CreatureSpawnEvent.SpawnReason.COMMAND)) {
									Pig pig = world.spawn(place, Pig.class, reason);
									there.add(pig.isValid());
									pig.remove();
								}
								player("Steve").teleport(place);
								log("pigs " + there + ", hurt " + hurt(player("Steve"), DamageType.FALL) + " " + hurt(player("Steve"), DamageType.GENERIC));
							}
						});
						// What the game puts into new parts of a world, and what the script puts there itself.
						command("e2ewild", (sender, args) -> steps(() -> {
							World wild = new WorldCreator("e2ewild").seed(1).createWorld();
							World calm = new WorldCreator("e2ecalm").seed(1).createWorld();
							area(calm).noMobs();
							for (World each : List.of(wild, calm)) {
								terrain().scatter(0.5, spot -> spot.spawn(Chicken.class)).addTo(each);
								Chunk middle = each.getSpawnLocation().getChunk();
								for (int i = 0; i < 144; i++) each.getChunkAt(middle.getX() + 20 + i / 12, middle.getZ() + i % 12).setForceLoaded(true);
								pause(20);
								Map<Boolean, Long> found = each.getLivingEntities().stream().collect(Collectors.partitioningBy(mob -> mob instanceof Chicken, Collectors.counting()));
								log(each.getName() + " " + (found.get(true) > 20) + " " + (found.get(false) > 0));
							}
							deleteWorld("e2ewild");
							deleteWorld("e2ecalm");
							log("wild is done");
						}));
					}

					private boolean hurt(Player player, DamageType type) {
						double before = player.getHealth();
						player.setNoDamageTicks(0);
						player.damage(1, DamageSource.builder(type).build());
						return player.getHealth() < before;
					}
				}
				""");
		server.run("robot Steve join");
		server.run("gamemode survival Steve");
		server.run("tp Steve 5.5 152 5.5");
		// Until that part of the world is really there.
		server.send("script run later(15, () -> log(\"loaded\"))");
		server.waitFor("[run] loaded");
		assertEquals(List.of("pigs [false, true], hurt false true", "pigs [true, true], hurt true true"), loggedBy("Rules", server.run("e2erules")));

		// Out of the bottom of the area, and then out of the world.
		server.run("script run player(\"Steve\").setHealth(20)");
		server.run("tp Steve 5.5 152 5.5");
		server.run("robot Steve wait");
		server.run("tp Steve 5.5 140 5.5");
		waitUntil(() -> valueOf("player(\"Steve\").getX() + \" \" + player(\"Steve\").getY() + \" \" + player(\"Steve\").getYaw()").equals("7.5 155.0 90.0"));
		server.run("tp Steve 30.5 140 5.5");
		server.run("robot Steve wait");
		server.run("tp Steve 5.5 140 5.5");
		server.run("robot Steve wait");
		assertEquals("5.5 140.0", valueOf("player(\"Steve\").getX() + \" \" + player(\"Steve\").getY()"));
		server.run("tp Steve 300.5 -80 5.5");
		waitUntil(() -> valueOf("player(\"Steve\").getLocation().distance(world(\"world\").getSpawnLocation()) < 2").equals("true"));
		assertEquals("20.0 0.0", valueOf("player(\"Steve\").getHealth() + \" \" + player(\"Steve\").getFallDistance()"));

		server.send("e2ewild");
		server.waitFor("[Rules] wild is done");
		assertEquals(List.of("e2ewild true true", "e2ecalm true false"), lastOf("Rules", 3).subList(0, 2));
		server.run("robot Steve leave");
		for (String name : List.of("Rules", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	@Test
	@Order(96)
	void npcsAndHologramsWork() throws IOException {
		loadRobot();
		String text = """
				public class Npcs extends Script {
					@Override
					public void load() {
						World world = world("world");
						placeholder("npcs", () -> "there");
						Location place = new Location(world, 1.5, 0, 0.5, 180, 0);
						Npc bob = npc(place, "<gold>Bob").skin("Notch").lookAtPlayers().size(1.5).onClick(player -> log("clicked by " + player.getName()));
						npc(place.clone().add(0, 0, 1), "", Cow.class, cow -> cow.setBaby());
						Hologram board = hologram(place.clone().add(0, 2, 0), "<gold>Hi", "%script_npcs%").size(3);
						hologram(place.clone().add(0, 3, 0), ItemStack.of(Material.DIAMOND));
						Npc far = npc(new Location(world, 1000, 0, 1000), "Far");
						command("e2enpcs", (sender, args) -> {
							for (Class<? extends Entity> type : List.of(Mannequin.class, Cow.class, TextDisplay.class, ItemDisplay.class)) {
								List<? extends Entity> found = List.copyOf(world.getEntitiesByClass(type));
								log(type.getSimpleName() + " " + found.size() + (found.isEmpty() ? "" : " " + found.getFirst().isPersistent()));
							}
						});
						// They come back a moment later.
						command("e2enobody", (sender, args) -> {
							console("minecraft:kill @e[type=!player]");
							console("e2enpcs");
						});
						command("e2ebob", (sender, args) -> {
							Mannequin mannequin = (Mannequin) bob.entity();
							log(mannequin.getProfile().name() + " " + Math.round(mannequin.getHeight() * 10) + " " + Math.round(mannequin.getYaw())
									+ " " + mannequin.getHealth());
							log(plain(((TextDisplay) board.entity()).text()).replace('\\n', '|'));
							board.lines("<red>" + args.length);
							log(plain(((TextDisplay) board.entity()).text()));
							bob.move(place.clone().add(0, 5, 0));
							log(mannequin.getLocation().getBlockY());
							bob.move(place);
						});
						command("e2efar <do>", (sender, args) -> {
							if (args[0].equals("load")) world.getChunkAt(62, 62).addPluginChunkTicket(plugin());
							if (args[0].equals("unload")) world.getChunkAt(62, 62).removePluginChunkTicket(plugin());
							if (args[0].equals("unload")) every(5, timer -> {
								world.unloadChunk(62, 62);
								if (far.entity() != null) return;
								timer.cancel();
								log("far away");
							});
							else later(15, () -> log("far " + (far.entity() != null)));
						});
					}
				}
				""";
		load("Npcs", text);
		server.run("robot Steve join");
		server.send("robot Steve wait");
		server.waitFor("Steve waited");
		server.run("script run later(15, () -> log(\"kept\"))");
		server.waitFor("[run] kept");
		List<String> there = List.of("Mannequin 1 false", "Cow 1 false", "TextDisplay 1 false", "ItemDisplay 1 false");
		assertEquals(there, loggedBy("Npcs", server.run("e2enpcs")));
		// Steve is west of Bob, and a bit north.
		assertEquals(List.of("Notch 27 108 20.0", "Hi|there", "0", "5"), loggedBy("Npcs", server.run("e2ebob")));
		assertEquals(List.of("clicked by Steve"), loggedBy("Npcs", server.run("robot Steve touch Bob right")));
		assertEquals(List.of("clicked by Steve"), loggedBy("Npcs", server.run("robot Steve touch Bob left")));

		// Not two of them.
		server.run("script reload Npcs");
		assertEquals(there, loggedBy("Npcs", server.run("e2enpcs")));
		// Bob doesn't mind.
		assertEquals(List.of("Mannequin 1 false", "Cow 1 false", "TextDisplay 0", "ItemDisplay 0"), loggedBy("Npcs", server.run("e2enobody")));
		server.run("script run later(15, () -> log(\"back\"))");
		server.waitFor("[run] back");
		assertEquals(there, loggedBy("Npcs", server.run("e2enpcs")));
		assertEquals("Notch 27 108 20.0", loggedBy("Npcs", server.run("e2ebob")).getFirst());

		for (int i = 0; i < 2; i++) {
			server.send("e2efar load");
			server.waitFor("[Npcs] far true");
			server.send("e2efar unload");
			server.waitFor("[Npcs] far away");
		}

		server.run("script disable Npcs");
		script("Npcs", text.substring(0, text.indexOf("Location place")) + text.substring(text.indexOf("command(\"e2enpcs\""), text.indexOf("command(\"e2ebob\"")) + "}}");
		Files.delete(scripts.resolve("-Npcs.java"));
		server.send("script reload Npcs");
		server.waitFor("Loaded Npcs in ");
		assertEquals(List.of("Mannequin 0", "Cow 0", "TextDisplay 0", "ItemDisplay 0"), loggedBy("Npcs", server.run("e2enpcs")));

		server.run("robot Steve leave");
		for (String name : List.of("Npcs", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Npcs");
		server.run("script reload Robot");
	}

	/** Clicks on an arrow, and waits for the other page. */
	private static void steveClicksNext(int slot) {
		server.send("robot Steve click " + slot + " left");
		server.send("robot Steve wait");
		server.waitFor("[Robot] Steve waited");
	}

	/** The screen that's open, the sidebar, and how much of the sidebar was sent since the last time. */
	private static String steveSees() {
		return loggedBy("Robot", server.run("robot Steve sees")).getLast().replace("Steve sees ", "");
	}

	@Test
	@Order(97)
	void anythingHasVariables() throws IOException {
		loadRobot();
		load("Things", """
				public class Things extends Script {
					private enum Rank { VIP }

					private record Note(String text, Location place, OfflinePlayer writer, Rank rank, List<ItemStack> items, Enchantment magic) {}

					private final World world = world("world");

					@Override
					public void load() {
						playerCommand("e2esaved", (player, args) -> {
							Cow cow = world.spawn(player.getLocation(), Cow.class);
							List<Map.Entry<Object, Class<?>>> values = new ArrayList<>();
							values.add(Map.entry(player, Player.class));
							values.add(Map.entry(Bukkit.getOfflinePlayer(player.getUniqueId()), OfflinePlayer.class));
							values.add(Map.entry(cow, Cow.class));
							values.add(Map.entry(world, World.class));
							values.add(Map.entry(world.getBlockAt(1, 2, 3), Block.class));
							values.add(Map.entry(Sound.BLOCK_NOTE_BLOCK_BELL, Sound.class));
							values.add(Map.entry(Biome.PLAINS, Biome.class));
							values.add(Map.entry(Enchantment.SHARPNESS, Enchantment.class));
							values.add(Map.entry(PotionEffectType.SPEED, PotionEffectType.class));
							values.add(Map.entry(Attribute.SCALE, Attribute.class));
							values.add(Map.entry(new Note("hi", player.getLocation(), player, Rank.VIP, List.of(ItemStack.of(Material.BREAD, 3)),
									Enchantment.SHARPNESS), Note.class));
							for (Map.Entry<Object, Class<?>> value : values) {
								vars.set("e2e", value.getKey());
								log(value.getValue().getSimpleName() + " " + value.getKey().equals(vars.get("e2e", value.getValue()))
										+ (value.getKey() instanceof Sound ? " " + vars.get("e2e") : ""));
							}
							vars.set("e2e", cow);
							cow.remove();
							log("gone " + vars.get("e2e", Cow.class));
							player.getInventory().setItem(3, ItemStack.of(Material.STICK, 7));
							vars.set("e2e", player.getInventory().getContents());
							player.getInventory().clear();
							player.getInventory().setContents(vars.get("e2e", ItemStack[].class));
							log("slot 3 " + player.getInventory().getItem(3).getAmount());
							vars.delete("e2e");
							vars.set("e2e", player.getInventory());
						});
						playerCommand("e2esword", (player, args) -> {
							PlayerInventory inventory = player.getInventory();
							inventory.setItemInMainHand(ItemStack.of(Material.IRON_SWORD));
							vars.of(inventory.getItemInMainHand()).add("kills", 1);
							log("kills " + vars.of(inventory.getItemInMainHand()).add("kills", 2));
							inventory.setItem(5, inventory.getItemInMainHand());
							inventory.setItemInMainHand(null);
							log("moved " + vars.of(inventory.getItem(5)).getInt("kills") + ", empty " + vars.of(inventory.getItemInMainHand()).getInt("kills"));
							Entity same = player;
							vars.of(same).set("e2e", 5);
							log("player " + vars.of(player).getInt("e2e"));
							vars.of(player).delete("e2e");
							vars.of(world).set("e2e", "world");
							vars.of(player.getChunk()).set("e2e", "chunk");
							log(vars.of(world).getString("e2e") + " " + vars.of(player.getChunk()).getString("e2e"));
							vars.of(world).delete("e2e");
							vars.of(player.getChunk()).delete("e2e");
							vars.of(inventory.getItemInMainHand()).set("kills", 1);
						});
						playerCommand("e2eblock", (player, args) -> {
							Block block = world.getBlockAt(3, 5, 3);
							block.setType(Material.CHEST);
							vars.of(block).set("owner", player);
							log("broke " + player.breakBlock(block));
							later(2, () -> {
								block.setType(Material.CHEST);
								log("after breaking " + vars.of(block).has("owner"));
								block.setType(Material.AIR);
							});
						});
						playerCommand("e2episton", (player, args) -> {
							Block piston = world.getBlockAt(14, 5, 3);
							org.bukkit.block.data.type.Piston data = (org.bukkit.block.data.type.Piston) Material.STICKY_PISTON.createBlockData();
							data.setFacing(BlockFace.EAST);
							piston.setBlockData(data);
							Block near = piston.getRelative(BlockFace.EAST);
							Block far = near.getRelative(BlockFace.EAST);
							near.setType(Material.STONE);
							vars.of(near).set("name", "Rocky");
							piston.getRelative(BlockFace.DOWN).setType(Material.REDSTONE_BLOCK);
							later(10, () -> {
								log("pushed " + far.getType() + " " + vars.of(near).getString("name") + " " + vars.of(far).getString("name"));
								piston.getRelative(BlockFace.DOWN).setType(Material.AIR);
							});
							later(20, () -> {
								log("pulled " + near.getType() + " " + vars.of(near).getString("name") + " " + vars.of(far).getString("name"));
								piston.setType(Material.AIR);
								near.setType(Material.AIR);
							});
						});
					}
				}
				""");
		server.run("robot Steve join");
		server.run("script run later(15, () -> log(\"ready\"))");
		server.waitFor("[run] ready");
		List<String> output = server.run("robot Steve use e2esaved");
		assertEquals(List.of("Player true", "OfflinePlayer true", "Cow true", "World true", "Block true", "Sound true minecraft:block.note_block.bell",
				"Biome true", "Enchantment true", "PotionEffectType true", "Attribute true", "Note true", "gone null", "slot 3 7"),
				loggedBy("Things", output));
		assertHas(output, "Can't save a CraftInventoryPlayer in variable 'e2e'. Save numbers, text, true/false, lists, maps, records, enums, ids,"
				+ " players, times or Bukkit types like Location and ItemStack, or start the name with - to keep it in memory only.");
		output = server.run("robot Steve use e2esword");
		assertEquals(List.of("kills 3", "moved 3, empty 0", "player 5", "world chunk"), loggedBy("Things", output));
		assertHas(output, "Air can't have variables. Look first if there is an item: if (!item.isEmpty()) ...");
		server.send("robot Steve use e2eblock");
		server.waitFor("[Things] broke true");
		server.waitFor("[Things] after breaking false");
		server.send("robot Steve use e2episton");
		server.waitFor("[Things] pushed STONE null Rocky");
		server.waitFor("[Things] pulled STONE Rocky null");
		server.run("robot Steve leave");
		for (String name : List.of("Things", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Things");
		server.run("script reload Robot");
	}

	@Test
	@Order(98)
	void codeCanWait() throws IOException {
		loadRobot();
		load("Waits", """
				public class Waits extends Script {
					@Override
					public void load() {
						on(CreatureSpawnEvent.class, event -> {
							if (event.getEntity() instanceof Cow) log("spawns " + Bukkit.isPrimaryThread());
						});
						on(EntityExplodeEvent.class, event -> log("explodes " + event.getEntity().getType()));
						command("e2ewait", (sender, args) -> steps(() -> {
							World world = world("world");
							int start = Bukkit.getCurrentTick();
							log("now " + Bukkit.isPrimaryThread());
							pause(ticks(3));
							log("later " + (Bukkit.getCurrentTick() - start) + " " + Bukkit.isPrimaryThread());

							// Nobody was ever there, so the server has to make this place first.
							Location far = new Location(world, 4000.5, 100, 4000.5);
							far.getBlock().setType(Material.GLASS);
							log("block " + far.getBlock().getType() + " " + far.isChunkLoaded());
							far.getChunk().setForceLoaded(true);
							pause(ticks(10));
							Cow cow = world.spawn(far.clone().add(0, 1, 0), Cow.class);
							pause(ticks(1));
							log("cow " + cow.isValid() + " " + cow.teleport(new Location(world, -4000, 90, 0)) + " " + cow.getLocation().getBlockX());
							cow.remove();
							TNTPrimed tnt = world.spawn(far.clone().add(0, 1, 0), TNTPrimed.class);
							tnt.setFuseTicks(1);
							pauseUntil(() -> !tnt.isValid());
							log("glass " + far.getBlock().getType());
							far.getChunk().setForceLoaded(false);

							World other = new WorldCreator("e2ewaits").createWorld();
							log("world " + other.getName() + " " + other.getSpawnLocation().getBlock().getChunk().isLoaded());
							Player steve = player("Steve");
							steve.teleport(other.getSpawnLocation());
							log("steve " + steve.getWorld().getName());
							steve.teleport(world.getSpawnLocation());
							log("gone " + Bukkit.unloadWorld(other, false));
							console("e2esay hi");
							steve.performCommand("e2esay there");
							menu("Steps", 1).open(steve);
							steve.give(ItemStack.of(Material.CAKE));
							log("done");
						}));
						command("e2esay", (sender, args) -> log(sender.getName() + " says " + args[0]));
						playerCommand("e2epet", (player, args) -> steps(player, () -> {
							try {
								String name = ask(player, "Name?");
								log(name + " " + confirm(player, "Call it " + name + "?") + " " + confirm(player, "Really?"));
								pause(minutes(5));
							} finally {
								log("bye " + player.getName());
							}
						}));
						command("e2eoops", (sender, args) -> steps(() -> {
							pause(1);
							log(1 / Integer.parseInt("0"));
						}));
						command("e2eleave", (sender, args) -> steps(player("Steve"), () -> {
							console("robot Steve leave");
							log("left");
							pause(1);
							log("never");
						}));
						command("e2eend", (sender, args) -> {
							steps(() -> {
								try {
									pause(minutes(5));
								} finally {
									log("cleaned up");
								}
							});
							async(() -> steps(() -> {
								log("from async " + Bukkit.isPrimaryThread());
								console("script disable Waits");
								log("still here");
								pause(1);
								log("never");
							}));
						});
					}

					@Override
					public void unload() {
						log("unload");
					}
				}
				""");
		server.run("robot Steve join");
		server.send("e2ewait");
		server.waitFor("[Waits] done");
		assertEquals(List.of("now true", "later 3 true", "block GLASS true", "spawns true", "cow true true -4000", "explodes TNT", "glass AIR",
				"world e2ewaits true", "steve e2ewaits", "gone true", "CONSOLE says hi", "Steve says there", "done"),
				loggedBy("Waits", server.allLines()));
		assertTrue(steveSees().startsWith("Steps"));
		server.run("robot Steve press escape");

		server.run("robot Steve heard");
		server.run("robot Steve use e2epet");
		assertEquals("Name?", steveHeard());
		server.run("robot Steve say Rex");
		server.run("robot Steve wait");
		server.waitFor("[Robot] Steve waited");
		server.run("robot Steve shown");
		server.run("robot Steve fill 0");
		server.run("robot Steve wait");
		server.waitFor("[Robot] Steve waited");
		server.send("robot Steve fill escape");
		server.waitFor("[Waits] Rex true false");
		assertEquals(List.of("bye Steve"), loggedBy("Waits", server.run("robot Steve leave")));

		server.run("robot Steve join");
		assertEquals(List.of("left"), loggedBy("Waits", server.run("e2eleave")));
		server.send("e2eoops");
		server.waitFor("Error in Waits.java line 56 (steps): ArithmeticException: / by zero");
		server.send("e2eend");
		server.waitFor("Disabled Waits.");
		server.waitFor("[Waits] still here");
		server.run("robot Steve wait");
		server.waitFor("[Robot] Steve waited");
		List<String> all = loggedBy("Waits", server.allLines());
		assertEquals(List.of("from async true", "unload", "cleaned up", "still here"), all.subList(all.indexOf("left") + 1, all.size()));
		for (String name : List.of("-Waits", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		server.run("script reload Robot");
	}

	@Test
	@Order(99)
	void websitesAndDiscordWork() throws IOException {
		loadRobot();
		try (TestWebsite website = new TestWebsite()) {
			website.page("/zen", "Keep it símple");
			website.page("/weather", "[{\"city\": \"Berlin\", \"now\": {\"rain\": 2, \"wind\": 5}}]");
			website.page("/api/webhooks/1/secret", _ -> new TestWebsite.Answer(204, ""));
			website.page("/scores", request -> new TestWebsite.Answer(201, "{\"rank\": 3, \"key\": \"" + request.headers().get("Authorization").getFirst() + "\"}"));
			load("Online", """
					public class Online extends Script {
						private record Now(double rain) {}
						private record Weather(String city, Now now) {}
						private record Score(Player player, Material tool, List<Integer> points) {}
						private record Saved(int rank, String key) {}

						@Override
						public void load() {
							String website = "%s";
							playerCommand("e2escore", (player, args) -> {
								Score score = new Score(player, Material.STONE, List.of(1, 2));
								fetch(request(website + "/scores").header("Authorization", "Bearer 1").post(score), Saved.class, saved -> log(saved));
							});
							command("e2efetch", (sender, args) -> {
								fetch(website + "/zen", text -> log(text + " " + Bukkit.isPrimaryThread()));
							});
							command("e2ejson", (sender, args) -> {
								fetch(website + "/weather", Weather[].class, all -> log(all[0]));
							});
							command("e2esteps", (sender, args) -> steps(() -> {
								log("before");
								log(fetch(website + "/zen") + " " + Bukkit.isPrimaryThread());
								try {
									fetch(website + "/nothing");
								} catch (WebException e) {
									log(e.getMessage() + " " + e.status());
								}
								log(fetch(website + "/weather", Weather[].class)[0].now().rain());
							}));
							command("e2easync", (sender, args) -> async(() -> log(fetch(website + "/zen") + " " + Bukkit.isPrimaryThread())));
							command("e2enothing", (sender, args) -> {
								fetch(website + "/nothing", text -> log("never"));
							});
							String webhook = website + "/api/webhooks/1/secret";
							on(AsyncChatEvent.class, EventPriority.MONITOR, event -> discord(webhook, event.getPlayer(), plain(event.message())));
							on(PlayerJoinEvent.class, event -> discord(webhook, plain(event.joinMessage())));
						}
					}
					""".formatted(website.address("")));
			server.send("e2efetch");
			server.waitFor("[Online] Keep it símple true");
			server.send("e2ejson");
			server.waitFor("[Online] Weather[city=Berlin, now=Now[rain=2.0]]");
			server.send("e2esteps");
			server.waitFor("[Online] before");
			server.waitFor("[Online] Keep it símple true");
			server.waitFor("[Online] 127.0.0.1 answers with error 404: there's nothing at this address. 404");
			server.waitFor("[Online] 2.0");
			server.send("e2easync");
			server.waitFor("[Online] Keep it símple false");
			server.send("e2enothing");
			server.waitFor("Error in Online.java line 32 (fetch): WebException: 127.0.0.1 answers with error 404: there's nothing at this address.");

			website.requests.clear();
			server.run("robot Steve join");
			server.run("robot Steve say hello **you**");
			waitUntil(() -> website.requests.size() == 2);
			String joined = website.requests.getFirst().text();
			assertTrue(joined.startsWith("{\"content\":\"Steve joined the game\","), joined);
			String said = website.requests.getLast().text();
			assertTrue(said.startsWith("{\"username\":\"Steve\",\"avatar_url\":\"https://mc-heads.net/avatar/"), said);
			assertTrue(said.contains(",\"content\":\"hello **you**\","), said);
			server.run("robot Steve use e2escore");
			server.waitFor("[Online] Saved[rank=3, key=Bearer 1]");
			String score = website.requests.getLast().text();
			assertTrue(score.matches("\\{\"player\":\"[0-9a-f-]{36}\",\"tool\":\"STONE\",\"points\":\\[1,2]}"), score);
			server.run("robot Steve leave");
		}
		for (String name : List.of("Online", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	private static void waitUntil(BooleanSupplier condition) {
		long end = System.nanoTime() + 20_000_000_000L;
		while (!condition.getAsBoolean()) {
			assertTrue(System.nanoTime() < end, "It never happened");
			LockSupport.parkNanos(5_000_000);
		}
	}

	@Test
	@Order(100)
	void scriptsShareCode() throws IOException {
		Path bank = scripts.resolveSibling("shared").resolve("Bank.java");
		String text = """
				class Bank {
					private static int money;

					static int add(Script script, int amount) {
						if (amount < 0) throw new IllegalArgumentException("no loans");
						script.later(1, () -> broadcast("<green>" + script.name() + " added " + amount));
						return money += amount;
					}
				}
				""";
		Files.writeString(bank, text);
		for (String name : List.of("Shop", "Quest")) {
			script(name, """
					public class NAME extends Script {
						@Override
						public void load() {
							command("e2eNAME <money:number>", (sender, args) -> log("sees " + Bank.add(this, Integer.parseInt(args[0]))));
						}
					}
					""".replace("NAME", name));
		}
		server.send("script reload Shop");
		server.waitFor("Reloaded the shared code and 1 script in ");
		server.send("script reload Quest");
		server.waitFor("Loaded Quest in ");
		assertEquals(List.of("sees 5"), loggedBy("Shop", server.run("e2eshop 5")));
		server.waitFor("Shop added 5");
		assertEquals(List.of("sees 7"), loggedBy("Quest", server.run("e2equest 2")));
		assertHas(server.run("e2eshop -1"), "Error in shared/Bank.java line 5, called by Shop.java line 4 (/e2eshop): IllegalArgumentException: no loans");
		assertHas(server.run("script list"), "Shared (1): Bank");

		Files.writeString(bank, text.replace("+= amount", "+= amont"));
		server.send("script reload Shop");
		server.waitFor("shared/Bank.java line 7: cannot find symbol: variable amont. Did you mean amount?");
		server.waitFor("The shared code didn't reload (1 error); the old version is still used.");
		assertEquals(List.of("sees 8"), loggedBy("Shop", server.run("e2eshop 1")));
		Files.writeString(bank, text.replace("+= amount", "+= amount * 100"));
		server.send("script reload shared/Bank");
		server.waitFor("Reloaded the shared code and 2 scripts in ");
		assertEquals(List.of("sees 300"), loggedBy("Quest", server.run("e2equest 3")));

		for (Path file : List.of(bank, scripts.resolve("Shop.java"), scripts.resolve("Quest.java"))) Files.delete(file);
		for (String name : List.of("Shop", "Quest")) assertHas(server.run("script reload " + name), name + " was unloaded.");
		server.send("script reload Uses");
		server.waitFor("Reloaded the shared code and 1 script in ");
	}

	/** Commands that make scripts and tell about them. */
	@Test
	@Order(101)
	void adminsCanStartWithSomething() throws IOException {
		loadRobot();
		server.run("robot Steve join");
		server.send("script new tools/Greeter");
		server.waitFor("tools/Greeter is in scripts/tools/Greeter.java now, and it has a command: /greeter.");
		server.waitFor("Loaded tools/Greeter in ");
		server.run("robot Steve use greeter");
		assertEquals("It works!", steveHeard());
		assertHas(server.run("script new Robot"), "There's a script called Robot already.");
		assertHas(server.run("script example"), "  Homes - /home set, /home");
		server.send("script example vanish");
		server.waitFor("Vanish is in scripts/Vanish.java now.");
		server.waitFor("Loaded Vanish in ");
		assertEquals(Examples.all().get("Vanish"), Files.readString(scripts.resolve("Vanish.java")).replaceFirst("(?m)(^//.*\n)+", "").stripTrailing());

		List<String> info = server.run("script info vanish");
		assertHas(info, "Vanish was loaded ");
		assertHas(info, "Commands: /vanish");
		assertHas(info, "Events: PlayerJoinEvent, PlayerQuitEvent");
		assertHas(server.run("script info"), "All scripts together take ");

		assertHas(server.run("script project"), "plugins/script.java is a project now.");
		assertTrue(Files.exists(scripts.resolveSibling("gradle/wrapper/gradle-wrapper.properties")));
		List<String> versions = Files.readAllLines(scripts.resolveSibling("gradle.properties"));
		assertTrue(versions.contains("paper=" + System.getProperty("scriptjava.paper") + ".build.+"), versions.toString());
		assertTrue(System.getProperty("scriptjava.jar").endsWith("script.java-" + versions.get(2).replace("scriptjava=", "") + ".jar"), versions.toString());

		// What's running now is copied before the first time it's saved again.
		server.run("script run vars.set(\"e2ebackup\", 1)");
		for (int i = 0; i < 2; i++) assertHas(server.run("script save"), "Saved the variables.");
		try (Stream<Path> backups = Files.list(scripts.resolveSibling("backups"))) {
			List<String> names = backups.filter(Files::isRegularFile).map(file -> file.getFileName().toString()).toList();
			assertTrue(names.size() == 1 && names.getFirst().matches("variables-\\d{4}-\\d\\d-\\d\\d\\.yml"), names.toString());
		}
		server.run("script run vars.delete(\"e2ebackup\")");

		load("Known", """
				public class Known extends Script {
					@Override
					public void load() {
						command("e2eknown", "<who:offlineplayer>", (sender, args) -> {
							OfflinePlayer who = args.offlinePlayer("who");
							log(who.getName() + " " + who.isOnline() + " " + (who instanceof Player));
						});
					}
				}
				""");
		assertEquals(List.of("Steve true true"), loggedBy("Known", server.run("e2eknown steve")));
		assertEquals("fits []", typing("Steve", "e2eknown Alex"));
		server.run("robot Steve leave");
		assertEquals(List.of("Steve false false"), loggedBy("Known", server.run("e2eknown STEVE")));
		assertHas(server.run("e2eknown Eve"), "Nobody called Eve was here yet.");
		for (String name : List.of("tools/Greeter", "Vanish", "Known", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			assertHas(server.run("script reload " + name), " was unloaded.");
		}
		Files.delete(scripts.resolve("tools"));
	}

	/** What someone copies in the game has to be the same thing in a script. */
	@Test
	@Order(102)
	void codeForThingsInTheGame() throws IOException {
		loadRobot();
		server.run("robot Steve join");
		server.run("op Steve");
		server.run("tp Steve 10.25 -63 -3.5 100 90");
		List<String> copied = steveCopies("here");
		assertEquals(List.of("new Location(world(\"world\"), 10.25, -63, -3.5, 100, 90)", "new Location(world(\"world\"), 10.5, -63, -3.5, 90, 0)"), copied);
		assertEquals("true", valueOf(copied.getFirst() + ".equals(player(\"Steve\").getLocation())"));

		server.run("setblock 10 -64 -4 oak_stairs[facing=east]");
		copied = steveCopies("block");
		assertEquals(List.of("world(\"world\").getBlockAt(10, -64, -4)", "Material.OAK_STAIRS"), copied.subList(0, 2));
		assertEquals("true", valueOf(copied.getFirst() + ".getBlockData().equals(" + copied.getLast() + ")"));
		assertEquals("STAIRS", valueOf(copied.getFirst() + ".getBlockData().getMaterial().name().substring(4)"));

		server.run("give Steve bread 5");
		assertEquals(List.of("ItemStack.of(Material.BREAD, 5)"), steveCopies("hand"));
		for (String item : List.of("diamond_sword[enchantments={sharpness:3},damage=5,lore=[{text:\"a \\\"b\\\"\",color:red},\"it's\"],unbreakable={}]",
				"written_book[written_book_content={title:\"T\",author:\"A\",pages:[\"one\\\\ntwo\"]}]", "potion[potion_contents={potion:swiftness}]",
				"chest[container=[{slot:3,item:{id:diamond,count:7}}]]", "firework_rocket[fireworks={flight_duration:3}]")) {
			server.run("clear Steve");
			server.run("give Steve " + item);
			String code = steveCopies("hand").getFirst();
			assertTrue(code.startsWith("item(\""), code);
			assertEquals("true", valueOf(code + ".equals(player(\"Steve\").getInventory().getItemInMainHand())"), code);
		}
		server.run("clear Steve");
		server.run("robot Steve use script copy hand");
		assertEquals("You don't have anything in your hand.", steveHeard());
		assertEquals("7 DIAMOND", valueOf("item(\"DIAMOND 7\").getAmount() + \" \" + item(\"minecraft:diamond 7\").getType()"));
		server.send("script run item(\"dimond\")");
		server.waitFor("'dimond' isn't an item: Unknown item 'minecraft:dimond'");
		server.send("script run item(\"stick[damge=5]\")");
		server.waitFor("'stick[damge=5]' isn't an item: Unknown item component 'minecraft:damge'");

		server.run("robot Steve use script copy area");
		server.run("robot Steve press left");
		assertEquals("One corner is at 10 -64 -4. Now the other one.", steveHeard());
		server.run("tp Steve 4.5 -63 2.5");
		server.run("robot Steve press left");
		copied = steveCopied();
		assertEquals(List.of("area(world(\"world\"), 4, -64, -4, 10, -64, 2)"), copied);
		assertEquals("4 -64 -4 to 10 -64 2 in world", valueOf(copied.getFirst()));
		assertEquals("OAK_STAIRS", valueOf("world(\"world\").getBlockAt(10, -64, -4).getType()"));

		server.run("setblock 10 -64 -4 bedrock");
		server.run("deop Steve");
		server.run("robot Steve leave");
		Files.delete(scripts.resolve("Robot.java"));
		server.run("script reload Robot");
	}

	private static List<String> steveCopies(String what) {
		server.run("robot Steve use script copy " + what);
		return steveCopied();
	}

	/** What Steve gets with clicks on the messages since the last time. */
	private static List<String> steveCopied() {
		return loggedBy("Robot", server.run("robot Steve copied")).stream().map(line -> line.replace("Steve copied ", "")).toList();
	}

	/** What the console sees for this code. */
	private static String valueOf(String code) {
		server.send("script run " + code);
		return after("= ", server.waitFor("]: = "));
	}

	/** The ones in the docs that do the most. Their commands run once more with all the others, further below. */
	@Test
	@Order(103)
	void biggerExamplesWork() throws IOException {
		loadRobot();
		Path settings = Files.createDirectories(scripts.resolveSibling("settings"));
		Files.writeString(settings.resolve("Hill.yml"), "goal: 3\n");
		Files.writeString(settings.resolve("Combat.yml"), "time: 3s\n");
		Files.writeString(settings.resolve("Crate.yml"), "prizes: {bread 3: 1}\n");
		List<String> names = List.of("Claims", "Combat", "Crate", "Daily", "Hill", "Holograms", "Join", "Mute", "Quest", "Report");
		for (String name : names) load(name, Examples.all().get(name));
		load("Checks", """
				public class Checks extends Script {
					@Override
					public void load() {
						playerCommand("e2ebreak", (player, args) -> {
							Block block = player.getLocation().getBlock().getRelative(2, 0, 0);
							block.setType(Material.STONE);
							log(player.breakBlock(block) + " " + block.getType());
							block.setType(Material.AIR);
						});
						playerCommand("e2eexplode", (player, args) -> {
							Block block = player.getLocation().getBlock().getRelative(6, 0, 0);
							block.setType(Material.DIRT);
							block.getWorld().createExplosion(block.getLocation().add(0.5, 1.1, 0.5), 1);
							log("after the explosion: " + block.getType());
							block.setType(Material.AIR);
						});
						playerCommand("e2ebelow", (player, args) -> log(player.breakBlock(player.getLocation().getBlock().getRelative(BlockFace.DOWN))));
						playerCommand("e2ebag", (player, args) -> log(Stream.of(player.getInventory().getContents()).filter(Objects::nonNull)
								.map(item -> item.getType() + " " + item.getAmount()).sorted().collect(Collectors.joining(", "))));
						command("e2etexts", (sender, args) -> log(world("world").getEntitiesByClass(TextDisplay.class).stream()
								.map(text -> plain(text.text()).replace('\\n', '|')).toList()));
						on(PlayerDeathEvent.class, event -> log(event.getPlayer().getName() + " died"));
					}
				}
				""");
		server.run("robot Alex join");
		server.run("robot Steve join");
		server.run("op Alex");
		// Close to the spawn, only operators can click on blocks.
		server.run("tp Alex 104.5 -63 104.5 0 90");
		server.run("tp Steve 104.5 -63 106.5 0 90");
		// Without the tests above, they're new.
		assertTrue(heard("Alex").stream().anyMatch(message -> message.equals("+ Steve") || message.startsWith("Welcome, Steve! You're number ")));

		assertTrue(heard("Steve").contains("Your daily reward is ready. [Click here]"));
		for (int i = 0; i < 2; i++) server.run("robot Steve use daily");
		assertEquals(List.of("Day 1! Diamonds for you: 1", "You had it today. Come back tomorrow!"), heard("Steve"));

		server.run("robot Alex use claim");
		assertEquals(List.of("It's yours now."), heard("Alex"));
		server.run("robot Steve use claim");
		assertEquals(List.of("This is the land of Alex."), heard("Steve"));
		server.run("robot Steve shown");
		assertEquals(List.of("false STONE"), checks("Steve use e2ebreak"));
		server.run("robot Steve press use");
		assertEquals(List.of("action bar This is the land of Alex.", "action bar This is the land of Alex."), steveShown());
		assertEquals(List.of("after the explosion: DIRT"), checks("Steve use e2eexplode"));
		server.run("robot Alex use trust Steve");
		assertEquals(List.of("true AIR"), checks("Steve use e2ebreak"));
		server.run("robot Alex use trust Steve");
		assertEquals(List.of("false STONE"), checks("Steve use e2ebreak"));
		server.run("robot Alex use unclaim");
		assertEquals(List.of("Steve can build on your land now.", "Steve can't build on your land now.", "Everyone can build here again."), heard("Alex"));
		assertEquals(List.of("true AIR"), checks("Steve use e2ebreak"));
		assertEquals(List.of("after the explosion: AIR"), checks("Steve use e2eexplode"));

		server.run("robot Alex use crate set");
		assertEquals(List.of("That's a crate now."), heard("Alex"));
		server.run("tp Alex 104.5 -63 116.5");
		server.run("tp Steve 104.5 -63 104.5");
		server.run("clear Steve");
		server.run("robot Steve shown");
		server.run("robot Steve press use");
		assertEquals(List.of("action bar You need a key."), steveShown());
		assertEquals(List.of("false"), checks("Steve use e2ebelow"));
		assertHas(server.run("crate key Steve 2"), "Done.");
		server.run("tp Steve 104.5 -63 108.5");
		server.run("robot Steve press use");
		assertEquals(List.of("action bar Click on a crate with it."), steveShown());
		server.run("tp Steve 104.5 -63 104.5");
		server.run("robot Steve press use");
		assertTrue(steveSees().startsWith("What will it be?"));
		server.run("robot Steve press escape");
		waitUntil(() -> checks("Steve use e2ebag").equals(List.of("BREAD 3, TRIPWIRE_HOOK 1")));
		server.run("robot Steve press use");
		assertEquals(List.of("BREAD 3"), checks("Steve use e2ebag"));
		waitUntil(() -> steveSees().startsWith("nothing"));
		waitUntil(() -> checks("Steve use e2ebag").equals(List.of("BREAD 6")));

		server.run("robot Alex use hill start");
		server.waitFor("Alex is the king of the hill!");
		assertEquals(List.of("DIAMOND 5"), checks("Alex use e2ebag"));
		List<String> bars = steveShown().stream().filter(thing -> thing.contains("boss bar")).toList();
		assertEquals("boss bar Your points: 0 of 3 0.0 YELLOW", bars.getFirst());
		assertEquals("no boss bar", bars.getLast());

		server.run("tp Alex 104.5 -63 106.5");
		server.run("robot Alex use bob");
		server.run("tp Alex 104.5 -63 116.5");
		server.run("robot Steve heard");
		server.run("robot Steve touch Bob right");
		server.run("robot Steve touch Bob right");
		assertEquals(List.of("Bob: Oh no! The cows ate all my wheat."), heard("Steve"));
		waitUntil(() -> steveShown().stream().anyMatch(thing -> thing.startsWith("form ") && thing.contains("Do you want to bring Bob 10 wheat?")));
		server.run("robot Steve fill 0");
		waitUntil(() -> heard("Steve").contains("Bob: Thank you! I'll wait here."));
		steveTalksToBob();
		assertEquals(List.of("Bob: I still need 10 wheat."), heard("Steve"));
		server.run("give Steve wheat 12");
		server.run("robot Steve heard");
		steveTalksToBob();
		assertEquals(List.of("Bob: Now I can bake again! This is for you."), heard("Steve"));
		assertEquals(List.of("BREAD 6, EMERALD 5, WHEAT 2"), checks("Steve use e2ebag"));
		steveTalksToBob();
		assertEquals(List.of("Bob: Hi Steve! Do you like my bread?"), heard("Steve"));

		assertHas(server.run("mute Steve 10m a lot of spam"), "Steve can't talk for 10 minutes.");
		server.run("robot Steve say hello");
		waitUntil(() -> heard("Steve").contains("You can't talk for 10 minutes: a lot of spam"));
		server.run("robot Steve use me waves");
		assertEquals(List.of("You can't talk for 10 minutes: a lot of spam"), heard("Steve"));
		assertHas(server.run("unmute Steve"), "Steve can talk again.");
		server.send("robot Steve say hello again");
		server.waitFor("<Steve> hello again");

		server.run("robot Alex use holo create rules <gold>Be nice!");
		server.run("robot Alex use holo add rules <red>Don't cheat");
		server.run("script reload Holograms");
		server.run("robot Alex wait");
		server.waitFor("[Robot] Alex waited");
		assertEquals(List.of("[Be nice!|Don't cheat]"), loggedBy("Checks", server.run("e2etexts")));
		server.run("robot Alex heard");
		server.run("robot Alex use holo move nothing");
		assertEquals(List.of("There's no hologram with that name."), heard("Alex"));
		server.run("robot Alex use holo delete rules");
		assertEquals(List.of("[]"), loggedBy("Checks", server.run("e2etexts")));

		server.run("robot Steve use report Alex");
		assertEquals(List.of("form Report Alex |  | what SingleOptionInput, more TextInput | Send, Cancel"),
				steveShown().stream().filter(thing -> thing.startsWith("form")).toList());
		server.send("robot Steve fill 0 what=Cheating more=Flying");
		server.waitFor("[Report] Steve reports Alex: Cheating. Flying");
		assertEquals(List.of("Steve reports Alex: Cheating. Flying"), heard("Alex"));

		server.run("robot Eve join");
		assertTrue(heard("Steve").stream().anyMatch(message -> message.startsWith("Welcome, Eve! You're number ")));
		server.run("tp Eve 104.5 -63 106.5");
		// Nobody can be hurt right after they joined.
		server.send("script run every(2, timer -> { player(\"Steve\").attack(player(\"Eve\")); if (player(\"Eve\").getHealth() < 20)"
				+ " { timer.cancel(); log(\"hit\"); } })");
		server.waitFor("[run] hit");
		server.run("robot Eve heard");
		server.run("robot Eve use daily");
		assertEquals(List.of("Not while you're in a fight!"), heard("Eve"));
		assertEquals(List.of("Eve died"), checks("Eve leave"));
		waitUntil(() -> steveShown().contains("action bar You're safe."));

		for (String name : List.of("Alex", "Steve")) server.run("clear " + name);
		server.run("deop Alex");
		for (String name : List.of("Alex", "Steve")) server.run("robot " + name + " leave");
		for (String name : Stream.concat(names.stream(), Stream.of("Checks", "Robot")).toList()) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
		for (String name : List.of("Claims", "Combat", "Crate", "Hill", "Join", "Mute", "Report")) Files.delete(settings.resolve(name + ".yml"));
	}

	/** Chests that aren't in the world, with what real clicks do. The slots after the 9 in the chest are the player's. */
	@Test
	@Order(105)
	void storagesKeepItems() throws IOException {
		loadRobot();
		load("Chests", """
				public class Chests extends Script {
					@Override
					public void load() {
						Storage bank = storage("e2ebank", "<gold>Bank", 1).accepts(item -> item.getType() != Material.STICK)
								.onClose(player -> log(player.getName() + " closed it: " + vars.getMap("e2ebank", Integer.class, ItemStack.class).keySet()));
						playerCommand("e2ebank", (player, args) -> bank.open(player));
						playerCommand("e2esell", (player, args) -> askForItems(player, "Sell", 1, items -> log(player.getName() + " sold " + names(items))));
						playerCommand("e2ewait", (player, args) -> steps(player, () -> log("got " + names(askForItems(player, "Steps", 1)))));
						playerCommand("e2epockets", (player, args) -> log(names(Arrays.asList(player.getInventory().getContents()))));
						command("e2elook", (sender, args) -> log(names(bank.items())));
						on(PlayerQuitEvent.class, event -> log("left with " + names(Arrays.asList(event.getPlayer().getInventory().getContents()))));
					}

					List<String> names(List<ItemStack> items) {
						return items.stream().filter(Objects::nonNull).map(item -> item.getAmount() + " " + item.getType()).toList();
					}
				}
				""");
		server.run("robot Steve join");
		server.run("robot Bob join");
		server.run("give Steve bread 5");
		server.run("give Steve stick");
		server.run("give Steve bundle[bundle_contents=[{id:stick,count:1}]]");
		server.run("robot Steve use e2ebank");
		assertEquals("Bank | 0", steveSees());
		for (String click : List.of("36 shift", "37 shift", "38 shift", "37 left", "3 left", "37 left", "4 key1", "5 key2")) server.run("robot Steve click " + click);
		assertEquals(List.of("[5 BREAD]"), loggedBy("Chests", server.run("e2elook")));
		assertEquals(List.of("[1 STICK, 1 BUNDLE]"), loggedBy("Chests", server.run("robot Steve use e2epockets")));

		server.run("robot Bob use e2ebank");
		server.run("robot Bob click 0 shift");
		assertEquals(List.of("[]"), loggedBy("Chests", server.run("e2elook")));
		server.run("robot Bob click 44 shift");
		server.send("robot Steve press escape");
		server.waitFor("[Chests] Steve closed it: [0]");
		server.send("script reload Chests");
		server.waitFor("Reloaded Chests");
		assertTrue(loggedBy("Robot", server.run("robot Bob sees")).getLast().startsWith("Bob sees nothing"));
		assertEquals(List.of("[5 BREAD]"), loggedBy("Chests", server.run("e2elook")));

		server.run("robot Steve use e2esell");
		server.run("robot Steve click 37 shift");
		server.send("robot Steve press escape");
		server.waitFor("[Chests] Steve sold [1 STICK]");
		server.run("robot Steve use e2ewait");
		server.run("robot Steve click 38 shift");
		server.send("robot Steve press escape");
		server.waitFor("[Chests] got [1 BUNDLE]");

		server.run("give Bob apple 3");
		server.run("robot Bob use e2esell");
		server.run("robot Bob click 36 shift");
		assertEquals(List.of("[]"), loggedBy("Chests", server.run("robot Bob use e2epockets")));
		assertEquals(List.of("left with [3 APPLE]"), loggedBy("Chests", server.run("robot Bob leave")));
		server.run("robot Steve leave");
		assertFalse(String.join("\n", server.allLines()).contains("Bob sold"));
		for (String name : List.of("Chests", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	/** The first three slots are what the player gives and gets, then come the ones of the player. */
	@Test
	@Order(106)
	void tradesWork() throws IOException {
		loadRobot();
		load("Trading", """
				public class Trading extends Script {
					@Override
					public void load() {
						ScriptItem coin = customItem("e2ecoin", item(Material.GOLD_NUGGET, "<gold>Coin"));
						Trades trades = trades("<gold>Bob").trade(ItemStack.of(Material.EMERALD, 5), ItemStack.of(Material.DIAMOND))
								.trade(ItemStack.of(Material.EMERALD, 2), coin.item(), ItemStack.of(Material.APPLE, 3), player -> log("bought apples"))
								.trade(ItemStack.of(Material.APPLE), coin.item(2), player -> log("sold an apple"));
						playerCommand("e2etrades", (player, args) -> trades.open(player));
						playerCommand("e2epockets", (player, args) -> log(Stream.of(player.getInventory().getContents()).filter(Objects::nonNull)
								.map(item -> item.getAmount() + " " + item.getType()).sorted().toList()));
					}
				}
				""");
		server.run("robot Steve join");
		server.run("give Steve emerald 14");
		server.run("robot Steve use e2etrades");
		assertEquals("Bob | 0", steveSees());
		for (String click : List.of("30 left", "0 left", "2 shift")) server.run("robot Steve click " + click);
		server.run("robot Steve press escape");
		assertEquals(List.of("[2 DIAMOND, 4 EMERALD]"), loggedBy("Trading", server.run("robot Steve use e2epockets")), "as often as it goes");

		server.run("clear Steve");
		server.run("give Steve emerald 4");
		server.run("give Steve gold_nugget 5");
		server.run("robot Steve use e2etrades");
		for (String click : List.of("30 left", "0 left", "31 left", "1 left", "2 left")) server.run("robot Steve click " + click);
		server.run("robot Steve press escape");
		assertEquals(List.of("[4 EMERALD, 5 GOLD_NUGGET]"), loggedBy("Trading", server.run("robot Steve use e2epockets")), "it's not the item of the script");

		server.run("clear Steve");
		server.run("give Steve emerald 4");
		server.run("script item e2ecoin Steve");
		server.run("robot Steve use e2etrades");
		for (String click : List.of("30 left", "0 left", "31 left", "1 left")) server.run("robot Steve click " + click);
		server.send("robot Steve click 2 left");
		server.waitFor("[Trading] bought apples");
		server.run("robot Steve press escape");
		assertEquals(List.of("[2 EMERALD, 3 APPLE]"), loggedBy("Trading", server.run("robot Steve use e2epockets")));

		server.run("robot Steve use e2etrades");
		server.send("script reload Trading");
		server.waitFor("Reloaded Trading");
		assertTrue(loggedBy("Robot", server.run("robot Steve sees")).getLast().startsWith("Steve sees nothing"));
		server.run("robot Steve leave");
		for (String name : List.of("Trading", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	/** Mobs that a script made up are as strong as it says, and they stay what they are. */
	@Test
	@Order(107)
	void customMobsWork() throws IOException {
		loadRobot();
		load("Mobs", """
				public class Mobs extends Script {
					@Override
					public void load() {
						World world = world("world");
						int[] magic = {0};
						ScriptMob<Zombie> king = customMob("e2eking", Zombie.class, "<gold>King", zombie -> zombie.setAI(false))
								.health(300).damage(7).speed(2).size(1.5).xp(50).bossBar(BossBar.Color.RED)
								.drop(ItemStack.of(Material.GOLD_BLOCK, 2)).drop(ItemStack.of(Material.DIRT), 0)
								.every(5, zombie -> magic[0]++)
								.onHit((zombie, target) -> log("hit " + target.getName()))
								.onHurt((zombie, event) -> log("hurt by " + event.getCause()))
								.onHealthBelow(50, zombie -> log("below half, " + zombie.getHealth()))
								.onDeath(zombie -> log("dead"));
						king.onDeath((player, zombie) -> log("killed by " + player.getName() + ", " + king.hurtBy(zombie).size() + " helped"));
						customMob("e2etrader", Villager.class, "Trader", villager -> {
							villager.setAI(false);
							MerchantRecipe recipe = new MerchantRecipe(ItemStack.of(Material.DIRT), 5);
							recipe.addIngredient(ItemStack.of(Material.STONE));
							villager.setRecipes(List.of(recipe));
						}).onRightClick((player, villager) -> log("clicked by " + player.getName()));
						ScriptMob<Husk> special = customMob("e2ehusk", Husk.class, "").naturally(100);

						playerCommand("e2eking <do>", (player, args) -> {
							Zombie zombie = king.all().isEmpty() ? null : king.all().getFirst();
							switch (args[0]) {
								case "look" -> log(king.all().size() + ", " + zombie.getHealth() + " health, speed "
										+ Math.round(zombie.getAttribute(Attribute.MOVEMENT_SPEED).getValue() * 100) + ", height " + Math.round(zombie.getHeight() * 100));
								case "attack" -> {
									player.setHealth(20);
									zombie.attack(player);
									log("he has " + player.getHealth());
								}
								case "code" -> {
									player.setHealth(20);
									player.setNoDamageTicks(0);
									player.damage(2, zombie);
									log("he has " + player.getHealth());
								}
								case "hurt" -> {
									zombie.setNoDamageTicks(0);
									zombie.damage(160, player);
								}
								case "drops" -> {
									List<Item> items = List.copyOf(world.getEntitiesByClass(Item.class));
									log(items.stream().map(item -> item.getItemStack().getAmount() + " " + item.getItemStack().getType()).toList());
									items.forEach(Entity::remove);
								}
								case "drown" -> {
									zombie.setConversionTime(1);
									later(5, () -> log("still " + king.all().size()));
								}
								case "magic" -> {
									int before = magic[0];
									later(20, () -> log("magic " + (magic[0] - before)));
								}
								case "natural" -> {
									Location place = player.getLocation();
									for (var reason : List.of(CreatureSpawnEvent.SpawnReason.NATURAL, CreatureSpawnEvent.SpawnReason.SPAWNER)) {
										Husk husk = world.spawn(place, Husk.class, reason);
										log(reason + " " + special.is(husk));
										husk.remove();
									}
								}
								case "farm" -> {
									Location place = player.getLocation();
									Chicken chicken = world.spawn(place, Chicken.class);
									ScriptMob<Zombie> zombies = customMob("e2efarm", Zombie.class, "");
									// Some small ones ride on a chicken when there's one.
									later(2, () -> {
										for (int i = 0; i < 2000; i++) zombies.spawn(place).remove();
										log("chicken " + chicken.isValid() + ", a mount " + chicken.isChickenJockey() + ", " + chicken.getPassengers().size() + " riders");
										chicken.remove();
									});
								}
								case "many" -> {
									Location place = player.getLocation();
									ScriptMob<Spider> spiders = customMob("e2espider", Spider.class, "");
									ScriptMob<Zombie> zombies = customMob("e2ezombie", Zombie.class, "").health(30);
									ScriptMob<Skeleton> skeletons = customMob("e2eskeleton", Skeleton.class, "");
									int before = world.getEntities().size();
									for (int i = 0; i < 300; i++) {
										spiders.spawn(place);
										zombies.spawn(place);
										skeletons.spawn(place);
									}
									log(world.getEntities().size() - before + " new, " + zombies.all().stream()
											.filter(each -> !each.isAdult() || each.isInsideVehicle() || each.getHealth() != 30).count() + " strange, "
											+ skeletons.all().stream().filter(each -> each.getEquipment().getItemInMainHand().getType() == Material.BOW).count() + " bows");
									for (ScriptMob<?> kind : List.of(spiders, zombies, skeletons)) kind.all().forEach(Entity::remove);
									log(world.getEntities().size() - before + " left");
								}
							}
						});
					}
				}
				""");
		server.run("robot Steve join");
		server.run("gamemode survival Steve");
		server.run("tp Steve 104.5 -63 104.5");
		// Until that part of the world is really there.
		server.run("script run later(15, () -> log(\"loaded\"))");
		server.waitFor("[run] loaded");
		// What other tests dropped here.
		server.run("minecraft:kill @e[type=!player]");
		assertHas(server.run("script mob e2eking Steve"), "A e2eking is where Steve is.");
		assertEquals(List.of("1, 300.0 health, speed 46, height 293"), loggedBy("Mobs", server.run("robot Steve use e2eking look")));
		waitUntil(() -> steveShown().contains("boss bar King 1.0 RED"));
		assertEquals(List.of("hit Steve", "he has 13.0"), loggedBy("Mobs", server.run("robot Steve use e2eking attack")));
		assertEquals(List.of("he has 18.0"), loggedBy("Mobs", server.run("robot Steve use e2eking code")), "that wasn't the king");
		server.send("robot Steve use e2eking magic");
		server.waitFor("[Mobs] magic 4");
		server.send("robot Steve use e2eking drown");
		server.waitFor("[Mobs] still 1");
		assertEquals(List.of("NATURAL true", "SPAWNER false"), loggedBy("Mobs", server.run("robot Steve use e2eking natural")));
		assertEquals(List.of("900 new, 0 strange, 300 bows", "0 left"), loggedBy("Mobs", server.run("robot Steve use e2eking many")));
		server.send("robot Steve use e2eking farm");
		server.waitFor("[Mobs] chicken true, a mount false, 0 riders");

		// It's still the same one after a reload.
		server.send("script reload Mobs");
		server.waitFor("Reloaded Mobs");
		assertHas(loggedBy("Mobs", server.run("robot Steve use e2eking look")), "1, 300.0 health");
		server.run("robot Steve use e2eking hurt");
		// Zombies have some armor.
		server.waitFor("[Mobs] below half, 142.");
		waitUntil(() -> steveShown().stream().anyMatch(shown -> shown.startsWith("boss bar") && shown.contains("0.47")));
		server.run("script run later(100, () -> log(\"sunny\"))");
		server.waitFor("[run] sunny");
		assertEquals(List.of("hurt by ENTITY_ATTACK"), server.allLines().stream().filter(line -> line.contains("[Mobs] hurt"))
				.map(line -> after("[Mobs] ", line)).toList());
		assertEquals(List.of("hurt by ENTITY_ATTACK", "dead", "killed by Steve, 1 helped"),
				loggedBy("Mobs", server.run("robot Steve use e2eking hurt")));
		assertEquals(List.of("[2 GOLD_BLOCK]"), loggedBy("Mobs", server.run("robot Steve use e2eking drops")));
		waitUntil(() -> steveShown().contains("no boss bar"));

		server.run("script mob e2etrader Steve");
		assertEquals(List.of("clicked by Steve"), loggedBy("Mobs", server.run("robot Steve touch Trader right")));
		assertEquals("nothing | 0", steveSees());
		assertHas(server.run("script info Mobs"), "Mobs: e2ehusk, e2eking, e2etrader");

		server.run("minecraft:kill @e[type=!player]");
		server.run("robot Steve leave");
		for (String name : List.of("Mobs", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	/** Near players in a world, and always the same number in an area. */
	@Test
	@Order(124)
	void mobsAppearByThemselves() throws IOException {
		loadRobot();
		load("Homes", """
				public class Homes extends Script {
					private World moon;
					private ScriptMob<Husk> martian;
					private ScriptMob<Zombie> boss;
					private final List<ScriptMob<?>> others = new ArrayList<>();
					private Zombie before;

					@Override
					public void load() {
						makeMoon();
						martian = customMob("e2emartian", Husk.class, "<gold>Martian").size(1.2).spawnsIn(moon, 5);
						boss = customMob("e2eboss", Zombie.class, "Boss", zombie -> zombie.setAI(false)).onlyOne()
								.spawnsIn(area(moon, 200, -60, 0, 220, -50, 20), 1, seconds(20));
						for (Class<? extends LivingEntity> type : List.of(Cow.class, Spider.class, Ghast.class, Slime.class, Horse.class, Ravager.class,
								Phantom.class, Cod.class, Guardian.class, ArmorStand.class)) {
							others.add(customMob("e2e" + type.getSimpleName(), type, "").spawnsIn(area(moon, -20, -61, -20, 20, -40, 20), 1));
						}
						playerCommand("e2ehomes <do> [x]", (player, args) -> {
							switch (args[0]) {
								case "go" -> player.teleport(new Location(moon, Integer.parseInt(args[1]), -60, 0.5));
								case "martians" -> log(martian.all().size() + " martians, " + martian.all().stream().filter(husk -> husk.isValid() && !husk.isPersistent()
										&& husk.getY() == -60 && husk.getLocation().distance(player.getLocation()) < 97).count() + " good, "
										+ moon.getEntitiesByClass(Husk.class).size() + " husks");
								case "others" -> log("missing " + others.stream().filter(kind -> kind.all().size() != 1).map(kind -> kind.all().size() + " "
										+ moon.getEntities().stream().filter(kind::is).count() + " of " + others.indexOf(kind)).toList() + ", swims " + others.get(7).all().getFirst().isInWater());
								case "boss" -> {
									log(boss.all().size() + " bosses, " + (!boss.all().isEmpty() && boss.all().getFirst().equals(before) ? "the same" : "not the same"));
									if (!boss.all().isEmpty()) before = boss.all().getFirst();
								}
								case "kill" -> boss.all().getFirst().setHealth(0);
								case "peaceful" -> moon.setDifficulty(Difficulty.PEACEFUL);
								case "again" -> {
									deleteWorld("e2emoon");
									makeMoon();
								}
							}
						});
					}

					private void makeMoon() {
						moon = flatWorld("e2emoon");
						moon.setDifficulty(Difficulty.NORMAL);
						moon.setGameRule(GameRules.SPAWN_MOBS, false);
						for (int x = 8; x < 16; x++) for (int z = 8; z < 16; z++) for (int y = -63; y < -60; y++) moon.getBlockAt(x, y, z).setType(Material.WATER);
					}
				}
				""");
		server.run("robot Steve join");
		// Nobody follows them then.
		server.run("gamemode creative Steve");
		goHome(0);
		waitForMartians();
		assertEquals(List.of("missing [], swims true"), homes("others"));
		assertEquals(List.of("0 bosses, not the same"), homes("boss"));

		goHome(180);
		sprint(5);
		assertEquals(List.of("1 bosses, not the same"), homes("boss"));
		// The first ones are gone, because nobody is there any more.
		waitForMartians();
		assertEquals(List.of("1 bosses, the same"), homes("boss"));
		server.run("robot Steve use e2ehomes kill");
		sprint(15);
		assertEquals(List.of("0 bosses, not the same"), homes("boss"));
		sprint(10);
		assertEquals(List.of("1 bosses, not the same"), homes("boss"));

		// When that part of the world unloads, it's not dead, so the next one doesn't have to wait.
		server.run("robot Steve use e2ehomes go 3000");
		sprint(60);
		assertEquals(List.of("0 bosses, not the same"), homes("boss"));
		goHome(180);
		sprint(5);
		assertEquals(List.of("1 bosses, not the same"), homes("boss"));

		sprint(60);
		server.send("script reload Homes");
		server.waitFor("Reloaded Homes");
		assertEquals(List.of("0 martians, 0 good, 0 husks"), homes("martians"));
		waitForMartians();
		server.run("robot Steve use e2ehomes peaceful");
		sprint(60);
		assertEquals(List.of("0 martians, 0 good, 0 husks"), homes("martians"));

		server.run("robot Steve use e2ehomes again");
		goHome(0);
		waitForMartians();

		server.run("robot Steve leave");
		for (String name : List.of("Homes", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
		server.run("script run deleteWorld(\"e2emoon\")");
	}

	/** Sometimes there are less, because the game takes the ones away that nobody meets. */
	private static void waitForMartians() {
		sprint(30);
		waitUntil(() -> {
			sprint(5);
			return homes("martians").equals(List.of("5 martians, 5 good, 5 husks"));
		});
	}

	private static void goHome(int x) {
		server.run("robot Steve use e2ehomes go " + x);
		// The world doesn't load faster when time does.
		server.run("script run later(40, () -> log(\"loaded\"))");
		server.waitFor("[run] loaded");
	}

	private static List<String> homes(String what) {
		return loggedBy("Homes", server.run("robot Steve use e2ehomes " + what));
	}

	/** Lets this many seconds of the game go by, as fast as the server can. */
	private static void sprint(int seconds) {
		server.send("tick sprint " + seconds + "s");
		server.waitFor("Sprint completed");
	}

	@Test
	@Order(108)
	void worldsComeAndGo() throws IOException {
		loadRobot();
		load("Places", """
				public class Places extends Script {
					@Override
					public void load() {
						World lobby = emptyWorld("e2elobby");
						Location spawn = lobby.getSpawnLocation();
						log(lobby.getKey() + " " + spawn.getX() + " " + spawn.getY() + " " + spawn.getZ() + " on "
								+ lobby.getBlockAt(0, 64, 0).getType() + ", next to " + lobby.getBlockAt(3, 64, 0).getType() + " " + lobby.getBiome(0, 64, 0).getKey().getKey());
						on(EntityDamageEvent.class, event -> {
							if (event.getEntity() instanceof Cow) {
								event.getEntity().remove();
								deleteWorld("e2ecopy");
							}
						});
						playerCommand("e2eworld <do> [name]", (player, args) -> {
							long start = System.nanoTime();
							switch (args[0]) {
								case "go" -> player.teleport(world(args[1]).getSpawnLocation());
								case "where" -> log("in " + player.getWorld().getName() + " at " + player.getLocation().getBlockX() + " " + player.getLocation().getBlockZ());
								case "time" -> {
									lobby.setTime(18000);
									lobby.setGameRule(GameRules.ADVANCE_TIME, false);
									long time = world("world").getTime();
									later(10, () -> log(lobby.getTime() + " " + (world("world").getTime() > time) + " " + world("world").getGameRuleValue(GameRules.ADVANCE_TIME)));
								}
								case "build" -> {
									lobby.getBlockAt(100, 80, 100).setType(Material.CHEST);
									((Chest) lobby.getBlockAt(100, 80, 100).getState()).getInventory().addItem(ItemStack.of(Material.DIAMOND, 7));
									lobby.setGameRule(GameRules.PVP, false);
									lobby.setSpawnLocation(new Location(lobby, 10, 81, 20));
									vars.of(lobby).set("games", 3);
									ArmorStand stand = lobby.spawn(new Location(lobby, 0.5, 65, 0.5), ArmorStand.class);
									log("built");
								}
								case "copy" -> {
									World copy = copyWorld("e2elobby", args[1]);
									log(((Chest) copy.getBlockAt(100, 80, 100).getState()).getInventory().getItem(0) + " pvp " + copy.getGameRuleValue(GameRules.PVP)
											+ " games " + vars.of(copy).getInt("games") + " spawn " + copy.getSpawnLocation().toVector()
											+ " new id " + !copy.getUID().equals(lobby.getUID()) + ", empty " + copy.getBlockAt(500, 64, 500).getType() + " " + copy.getBiome(500, 64, 500).getKey().getKey());
									vars.of(copy).add("games", 1);
									// All of this stays behind when the world goes.
									area(copy, 0, 0, 0, 20, 100, 20).onEnter(who -> {});
									npc(new Location(copy, 1.5, 65, 0.5), "Bob");
									hologram(new Location(copy, 1.5, 67, 0.5), "Hi");
									customMob("e2epig", Pig.class, "Pig").every(1, pig -> {}).spawn(new Location(copy, 0.5, 65, 1.5));
								}
								case "delete" -> {
									deleteWorld(args[1]);
									log(world(args[1]) + " " + java.nio.file.Files.exists(Bukkit.getServer().getLevelDirectory().resolve("dimensions/minecraft/" + args[1])));
								}
								case "kinds" -> {
									World flat = flatWorld("e2eflat");
									World normal = normalWorld("e2enormal");
									World nether = normalWorld("e2enether", World.Environment.NETHER);
									World forest = emptyWorld("e2eforest", Biome.FOREST);
									log(flat.getHighestBlockAt(5, 5).getType() + " at " + flat.getHighestBlockYAt(5, 5) + ", " + (normal.getHighestBlockYAt(5, 5) > 0) + " "
											+ normal.getEnvironment() + ", " + nether.getEnvironment() + " " + nether.getBlockAt(5, 0, 5).getType() + ", " + forest.getBiome(0, 64, 0).getKey().getKey());
									for (String name : List.of("e2eflat", "e2enormal", "e2enether", "e2eforest", "e2enowhere")) deleteWorld(name);
									log(Bukkit.getWorlds().stream().map(World::getName).toList());
								}
								case "tick" -> world("world").spawn(new Location(world("world"), 0.5, -200, 0.5), Cow.class);
							}
							Bukkit.getLogger().info("e2eworld " + String.join(" ", args) + " took " + (System.nanoTime() - start) / 1_000_000 + " ms");
						});
					}
				}
				""");
		assertEquals(List.of("minecraft:e2elobby 0.0 65.0 0.0 on STONE, next to AIR the_void"), loggedBy("Places", server.allLines()));
		server.run("robot Steve join");
		server.run("robot Steve use e2eworld build");
		server.run("robot Steve use e2eworld time");
		server.waitFor("[Places] 18000 true true");
		String copy = "ItemStack{DIAMOND x 7} pvp false games 3 spawn 10.0,81.0,20.0 new id true, empty AIR the_void";
		assertEquals(List.of(copy), loggedBy("Places", server.run("robot Steve use e2eworld copy e2ecopy")));
		server.run("robot Steve use e2eworld go e2ecopy");
		assertEquals(List.of("in e2ecopy at 10 20"), loggedBy("Places", server.run("robot Steve use e2eworld where")));
		// It takes the place of the one where Steve is.
		assertEquals(List.of(copy), loggedBy("Places", server.run("robot Steve use e2eworld copy e2ecopy")));
		assertEquals(List.of("in world at 0 0"), loggedBy("Places", server.run("robot Steve use e2eworld where")));

		// Things that die or get hurt do that while the server goes through its worlds.
		server.send("robot Steve use e2eworld tick");
		server.waitFor("(EntityDamageEvent): IllegalStateException: Worlds can't come and go in the middle of this event. Do it right after it, with later(1, () -> ...).");

		server.run("robot Steve use e2eworld go e2ecopy");
		server.run("robot Steve leave");
		server.run("script run later(40, () -> { deleteWorld(\"e2ecopy\"); log(\"deleted\"); })");
		server.waitFor("[run] deleted");
		server.run("robot Steve join");
		assertEquals(List.of("in world at 0 0"), loggedBy("Places", server.run("robot Steve use e2eworld where")));
		assertEquals(List.of("null false"), loggedBy("Places", server.run("robot Steve use e2eworld delete e2ecopy")));
		server.send("robot Steve use e2eworld kinds");
		assertTrue(server.waitFor("[Places] GRASS_BLOCK").endsWith("GRASS_BLOCK at -61, true NORMAL, NETHER BEDROCK, forest"));
		assertTrue(server.waitFor("[Places] [world").endsWith("[world, world_nether, world_the_end, e2elobby]"));

		for (var wrong : List.of(
				Map.entry("emptyWorld(\"my world\")", "'my world' can't be the name of a world. Use letters, numbers, - and _."),
				Map.entry("deleteWorld(\"world\")", "The server itself needs the world world. Take another name."),
				Map.entry("copyWorld(\"e2ewhere\", \"x\")", "There's no world called 'e2ewhere' now. Load it first, for example with emptyWorld(\"e2ewhere\")."),
				Map.entry("copyWorld(\"e2elobby\", \"E2ELobby\")", "A copy of 'e2elobby' needs another name."),
				Map.entry("async(() -> emptyWorld(\"e2easync\"))", "Worlds can only come and go on the main thread. Go back to it with sync(() -> ...)."))) {
			server.send("script run " + wrong.getKey());
			server.waitFor(wrong.getValue());
		}

		// A map in the layout that worlds had for years, like the ones on websites.
		Path folder = scripts.resolve("../../..");
		server.run("save-all flush");
		Path map = Files.createDirectories(folder.resolve("e2emap/region"));
		try (Stream<Path> files = Files.list(folder.resolve("world/dimensions/minecraft/e2elobby/region"))) {
			for (Path file : files.toList()) Files.copy(file, map.resolve(file.getFileName()));
		}
		Files.copy(folder.resolve("world/level.dat"), folder.resolve("e2emap/level.dat"));
		server.send("script run World map = emptyWorld(\"e2emap\"); map.getBlockAt(100, 80, 100).getType() + \" \" + map.getBlockAt(500, 64, 500).getType()");
		server.waitFor("= CHEST AIR");
		assertFalse(Files.exists(folder.resolve("e2emap")));
		server.run("script run deleteWorld(\"e2emap\")");

		load("Duel", Examples.all().get("Duel"));
		server.run("robot Alex join");
		server.run("robot Steve use duel Alex");
		server.send("robot Alex fill 0");
		waitUntil(() -> loggedBy("Places", server.run("robot Alex use e2eworld where")).equals(List.of("in duel-Steve at -2 0")));
		// Nothing can hurt a player until their game knows the new world.
		server.run("robot Alex heard");
		server.run("minecraft:kill Alex");
		server.waitFor("Steve won the duel!");
		assertEquals(List.of("in duel-Steve at 2 0"), loggedBy("Places", server.run("robot Steve use e2eworld where")));
		waitUntil(() -> loggedBy("Places", server.run("robot Steve use e2eworld where")).equals(List.of("in world at 0 0")));
		assertEquals(List.of("in world at 0 0"), loggedBy("Places", server.run("robot Alex use e2eworld where")));

		load("Creative", Examples.all().get("Creative"));
		String has = "Bukkit.getPlayer(\"Steve\").getGameMode() + \" \" + Stream.of(Bukkit.getPlayer(\"Steve\").getInventory().getContents()).map(String::valueOf).filter(item -> !item.equals(\"null\")).toList()";
		server.run("clear Steve");
		server.run("item replace entity Steve hotbar.4 with diamond 3");
		server.run("item replace entity Steve armor.head with iron_helmet");
		String survival = valueOf(has);
		assertTrue(survival.contains("DIAMOND x 3") && survival.contains("IRON_HELMET"), survival);
		server.run("robot Steve use creative");
		assertEquals("CREATIVE []", valueOf(has));
		server.run("item replace entity Steve hotbar.0 with beacon 64");
		server.run("robot Steve use creative");
		assertEquals(survival, valueOf(has));
		assertEquals(List.of("in world at 0 0"), loggedBy("Places", server.run("robot Steve use e2eworld where")));
		server.run("robot Steve use creative");
		assertEquals("CREATIVE [ItemStack{BEACON x 64}]", valueOf(has));
		server.run("robot Steve use creative");
		server.run("clear Steve");

		server.run("robot Steve leave");
		server.run("robot Alex leave");
		for (String name : List.of("Places", "Duel", "Creative", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	/** Ground from a script, with everything that can be on it. */
	@Test
	@Order(109)
	void groundIsMade() throws IOException {
		loadRobot();
		String planet = """
				public class Planet extends Script {
					@Override
					public void load() {
						terrain()
								.height((x, z) -> HEIGHT)
								.ground(Material.GRASS_BLOCK, Material.DIRT, Material.END_STONE)
								.biome(Biome.CHERRY_GROVE)
								.ore(Material.GOLD_BLOCK, 4, 5)
								.scatter(1, "e2ehut")
								.scatter(1, Material.SUNFLOWER)
								.scatter(1, TreeType.BIRCH)
								.scatter(1, spot -> {
									spot.chest(0, 0, 0, item("diamond 3"), item("bread"));
									if (spot.get(0, -1, 0) == Material.GRASS_BLOCK && spot.get(0, 0, 0) == Material.CHEST) spot.set(0, 1, 0, Material.LANTERN);
								})
								.scatter(5, spot -> spot.spawn(Husk.class).customName(text("Guard")))
								.scatter(5, spot -> spot.spawn(Spider.class))
								.scatter(1, spot -> {
									spot.set(0, 0, 0, Material.SPAWNER);
									CreatureSpawner spawner = (CreatureSpawner) spot.region().getBlockState(spot.x(), spot.y(), spot.z());
									spawner.setSpawnedType(EntityType.STRAY);
									spot.region().setBlockState(spot.x(), spot.y(), spot.z(), spawner);
								})
								.world("e2eplanet");

						command("e2ecount", (sender, args) -> {
							Map<Material, Integer> blocks = new EnumMap<>(Material.class);
							int chests = 0;
							int spawners = 0;
							for (int i = 0; i < 100; i++) {
								Chunk chunk = world("e2eplanet").getChunkAt(i % 10, i / 10);
								chunk.addPluginChunkTicket(plugin());
								for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) for (int y = -64; y < 120; y++) blocks.merge(chunk.getBlock(x, y, z).getType(), 1, Integer::sum);
								for (BlockState state : chunk.getTileEntities()) {
									if (state instanceof Chest chest && chest.getInventory().contains(Material.DIAMOND, 3) && chest.getInventory().contains(Material.BREAD)) chests++;
									if (state instanceof CreatureSpawner spawner && spawner.getSpawnedType() == EntityType.STRAY) spawners++;
								}
							}
							log("grass " + blocks.get(Material.GRASS_BLOCK) + " dirt " + blocks.get(Material.DIRT) + " stone " + blocks.get(Material.END_STONE) + " bedrock " + blocks.get(Material.BEDROCK)
									+ " gold " + blocks.get(Material.GOLD_BLOCK) + " planks " + blocks.get(Material.OAK_PLANKS) + " flowers " + blocks.get(Material.SUNFLOWER)
									+ " logs " + blocks.get(Material.BIRCH_LOG) + " chests " + chests + " lanterns " + blocks.get(Material.LANTERN) + " spawners " + spawners);
							later(20, () -> {
								List<Husk> guards = List.copyOf(world("e2eplanet").getEntitiesByClass(Husk.class));
								String all = guards.stream().allMatch(guard -> plain(guard.customName()).equals("Guard") && !guard.getRemoveWhenFarAway()) + "";
								Set<String> others = new TreeSet<>();
								for (Entity entity : world("e2eplanet").getEntities()) if (!(entity instanceof Husk)) others.add(entity.getType() + "");
								log("guards " + guards.size() + " " + all + " " + others);
								world("e2eplanet").removePluginChunkTickets(plugin());
							});
						});
					}
				}
				""";
		String hut = "area(world(\"world\"), 0, 200, 0, 4, 203, 4)";
		assertEquals("true", valueOf(hut + ".fill(Material.OAK_PLANKS); area(world(\"world\"), 1, 201, 1, 3, 202, 3).fill(Material.AIR); " + hut + ".save(\"e2ehut\"); "
				+ hut + ".fill(Material.AIR); true"));
		load("Planet", planet.replace("HEIGHT", "80"));
		server.send("e2ecount");
		String counts = after("[Planet] ", server.waitFor("[Planet] "));
		Map<String, Integer> found = new HashMap<>();
		for (var count : Pattern.compile("([a-z]+) (\\d+)").matcher(counts).results().toList()) found.put(count.group(1), Integer.valueOf(count.group(2)));
		int places = 100 * 16 * 16;
		assertEquals(places, found.get("bedrock"), counts);
		assertEquals(140 * places, found.get("stone") + found.get("gold"), counts);
		assertTrue(found.get("gold") > 1800 && found.get("gold") < 2100, counts);
		// The floors of the huts are in the ground, and there's earth below trees.
		assertTrue(found.get("grass") > places * 0.8 && found.get("grass") < places * 0.95, counts);
		assertTrue(found.get("dirt") > 3 * places && found.get("dirt") < 3.05 * places, counts);
		// 4 walls of 2 rows, a floor and a roof
		assertTrue(found.get("planks") > 60 * 82 && found.get("planks") < 110 * 82, counts);
		assertTrue(found.get("flowers") > 150 && found.get("flowers") <= 200, counts);
		for (String thing : List.of("logs", "chests", "lanterns", "spawners")) assertTrue(found.get(thing) > 40, counts);
		String guards = after("[Planet] guards ", server.waitFor("[Planet] guards "));
		assertTrue(guards.endsWith(" true [SPIDER]") && Integer.parseInt(guards.split(" ")[0]) > 400, guards);

		String at = "world(\"e2eplanet\").getHighestBlockYAt(%d, %d) + \" \" + world(\"e2eplanet\").getBiome(0, 80, 0).getKey().getKey()";
		String spawn = "world(\"e2eplanet\").getSpawnLocation().toVector()";
		assertEquals("0.0,81.0,0.0", valueOf(spawn));

		// The world is loaded now, and new places get the new ground.
		String grass = "area(world(\"e2eplanet\"), %1$d, %3$d, %2$d, %1$d + 31, %3$d, %2$d + 31).blocks().stream().filter(block -> block.getType() == Material.GRASS_BLOCK).count() > 600";
		load("Planet", planet.replace("HEIGHT", "90"));
		assertEquals("true", valueOf(grass.formatted(0, 0, 80)));
		assertEquals("true", valueOf(grass.formatted(1600, 0, 90)));
		// Also when it isn't loaded at that moment, and in a copy.
		load("Planet", planet.replace("HEIGHT", "100").replace("terrain()", "Bukkit.unloadWorld(\"e2eplanet\", true);\nterrain()"));
		assertEquals("true", valueOf(grass.formatted(0, 0, 80)));
		assertEquals("true", valueOf(grass.formatted(3200, 0, 100)));
		assertEquals("e2ecopy", valueOf("copyWorld(\"e2eplanet\", \"e2ecopy\").getName()"));
		assertEquals("true", valueOf(grass.replace("e2eplanet", "e2ecopy").formatted(4800, 0, 100)));

		load("Planet", planet.replace("HEIGHT", "100 / (x - 6400)"));
		server.run("script run later(1, () -> world(\"e2eplanet\").getChunkAt(400, 0))");
		server.waitFor("Error in Planet.java line 5 (terrain): ArithmeticException: / by zero");

		// A world of another kind that's loaded already, and one with the sky of the end, where no dragon should come.
		assertEquals("STONE", valueOf("emptyWorld(\"e2eother\").getBlockAt(0, 64, 0).getType()"));
		assertEquals("STONE", valueOf("terrain().height(100).world(\"e2eother\").getBlockAt(0, 64, 0).getType()"));
		assertEquals("GRASS_BLOCK", valueOf("world(\"e2eother\").getBlockAt(800, 100, 800).getType()"));
		server.send("script run terrain().height(60).world(\"e2eend\", World.Environment.THE_END).getBlockAt(100, 60, 0).getType()");
		String ground = server.waitFor("]: = ");
		boolean isIgnored = server.allLines().stream().anyMatch(line -> line.contains("This version of Paper can't change the ground"));
		assertTrue(ground.endsWith("GRASS_BLOCK") || isIgnored, ground);
		assertTrue(Files.readString(scripts.resolve("../../../world/dimensions/minecraft/e2eend/paper-world.yml")).contains("scan-for-legacy-ender-dragon: false"));

		for (String name : List.of("Planet", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
		for (String name : List.of("e2eplanet", "e2ecopy", "e2eother", "e2eend")) server.run("script run deleteWorld(\"" + name + "\")");
	}

	@Test
	@Order(111)
	void textsAreInYourLanguage() throws IOException {
		loadRobot();
		load("Waiting", """
				public class Waiting extends Script {
					@Override
					public void load() {
						playerCommand("e2ewait", (player, args) -> log("done")).cooldown(minutes(5));
						playerCommand("e2epart", (player, args) -> log("secret")).permission("my.secret");
						playerCommand("e2epart free", (player, args) -> log("free"));
						playerCommand("e2eamount", "<amount>", (player, args) -> log(args.number("amount")));
					}
				}
				""");
		reloadOnSave(true);
		server.send("script reload all");
		server.waitFor("]: Reloaded ");
		Path texts = scripts.resolveSibling("texts.yml");
		String usual = Files.readString(texts);
		assertTrue(usual.contains("\n  no-permission: You don't have permission to use <command>.\n"), usual);
		Files.writeString(texts, usual.replace("You don't have permission to use <command>.", "<gold>Das darfst du nicht.").replace("You can use <command> again in <time>.", "Warte noch <time>.")
				.replace("minutes: minutes", "minutes: Minuten").replace("<word> isn't a whole number.", "\"<word>: keine Zahl\""));
		server.waitFor("Read texts.yml again.");
		server.run("robot Steve join");
		server.run("robot Steve heard");
		for (String command : List.of("e2ewait", "e2ewait", "e2epart", "e2eamount x")) server.run("robot Steve use " + command);
		assertEquals(List.of("Warte noch 5 Minuten.", "Das darfst du nicht.", "x: keine Zahl"), heard("Steve"));
		Files.delete(texts);
		server.waitFor("Read texts.yml again.");
		assertEquals(usual, Files.readString(texts));
		server.run("robot Steve use e2epart");
		assertEquals("You don't have permission to use /e2epart.", steveHeard());
		server.run("robot Steve leave");
		reloadOnSave(false);
		server.send("script reload all");
		server.waitFor("]: Reloaded ");
		for (String name : List.of("Waiting", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	@Test
	@Order(110)
	void fireworksAndHeadsAreThere() throws IOException {
		loadRobot();
		load("Party", """
				public class Party extends Script {
					@Override
					public void load() {
						playerCommand("e2eparty", (player, args) -> steps(() -> {
							// Nothing hurts who just joined.
							pause(80);
							for (int i = 0; i < 5; i++) firework(player.getLocation(), Color.RED).detonate();
							pause(5);
							log("health " + player.getHealth());
							// The ones of the game do hurt.
							player.getWorld().spawn(player.getLocation(), Firework.class, rocket -> rocket.setFireworkMeta(firework(player.getLocation()).getFireworkMeta())).detonate();
							pause(5);
							log("hurt " + (player.getHealth() < 20));
						}));
						playerCommand("e2eheads", (player, args) -> {
							String picture = "b1dd4fe4a429abd665dfdb3e21321d6efa6a6b5e7b956db9c5d59c9efab25";
							ItemStack globe = head(picture, "<aqua>Globe", "<gray>Round");
							log(((SkullMeta) globe.getItemMeta()).getPlayerProfile().getTextures().getSkin() + " " + globe.isSimilar(head("http://textures.minecraft.net/texture/" + picture, "<aqua>Globe", "<gray>Round")));
							log(((SkullMeta) head("Notch", "<gold>Boss").getItemMeta()).getPlayerProfile().getName() + " " + plain(head(player, "<gold>Me").displayName()));
						});
					}
				}
				""");
		server.run("robot Steve join");
		server.run("robot Steve heard");
		server.run("gamemode survival Steve");
		server.run("robot Steve use e2eparty");
		server.waitFor("[Party] health 20.0");
		server.waitFor("[Party] hurt true");
		assertEquals(List.of("http://textures.minecraft.net/texture/b1dd4fe4a429abd665dfdb3e21321d6efa6a6b5e7b956db9c5d59c9efab25 true", "Notch [Me]"),
				loggedBy("Party", server.run("robot Steve use e2eheads")));
		server.run("robot Steve leave");
		for (String name : List.of("Party", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	@Test
	@Order(112)
	void playersStandStillFirst() throws IOException {
		loadRobot();
		load("Still", """
				public class Still extends Script {
					@Override
					public void load() {
						playerCommand("e2estill", (player, args) -> standStill(player, seconds(2), user -> log("still " + user.getName())));
						playerCommand("e2estay", (player, args) -> steps(() -> log("stayed " + standStill(player, seconds(5)))));
					}
				}
				""");
		server.run("robot Steve join");
		server.run("gamemode survival Steve");
		server.run("robot Steve shown");
		server.send("robot Steve use e2estill");
		server.waitFor("[Still] still Steve");
		assertEquals(List.of("action bar Don't move for 2 seconds.", "action bar Don't move for 1 second.", "action bar "), steveShown());
		server.run("robot Steve use e2estay");
		server.send("execute at Steve run tp Steve ~0.5 ~ ~");
		server.send("execute at Steve run tp Steve ~ ~ ~2");
		server.waitFor("[Still] stayed false");
		assertEquals(List.of("action bar Don't move for 5 seconds.", "action bar You moved."), steveShown());
		// Nothing hurts who just joined.
		server.send("script run later(80, () -> log(\"ready\"))");
		server.waitFor("[run] ready");
		server.run("robot Steve use e2estay");
		server.send("damage Steve 1");
		server.waitFor("[Still] stayed false");
		assertEquals("action bar You got hurt.", steveShown().getLast());
		server.send("robot Steve use e2estay");
		server.waitFor("[Still] stayed true");
		server.run("robot Steve leave");
		for (String name : List.of("Still", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	/** What Steve sees above Alex's head, or the other way around. */
	private static String reads(String who, String whose) {
		return loggedBy("Robot", server.run("robot " + who + " reads " + whose)).getLast().replace(who + " reads ", "");
	}

	@Test
	@Order(113)
	void nameTagsWork() throws IOException {
		loadRobot();
		load("Tags", """
				public class Tags extends Script {
					@Override
					public void load() {
						playerCommand("e2etag <text...>", (player, args) -> nameTag(player, args[0]));
						playerCommand("e2enotag", (player, args) -> nameTag(player, ""));
						playerCommand("e2euntag", (player, args) -> resetNameTag(player));
						playerCommand("e2eside", (player, args) -> sidebar(player, "Side", "a"));
						playerCommand("e2enoside", (player, args) -> hideSidebar(player));
					}
				}
				""");
		server.run("robot Steve join");
		server.run("robot Alex join");
		assertEquals("Alex", reads("Steve", "Alex"));
		server.run("robot Alex use e2etag <red>[Admin] <white><name> <gray>*");
		assertEquals("[Admin] Alex * in WHITE", reads("Steve", "Alex"));
		assertEquals("[Admin] Alex * in WHITE", reads("Alex", "Alex"));

		// With a sidebar it's another scoreboard.
		server.run("robot Steve use e2eside");
		assertEquals("nothing | Side: a", loggedBy("Robot", server.run("robot Steve sees")).getLast().replaceAll("Steve sees | \\| \\d+$", ""));
		assertEquals("[Admin] Alex * in WHITE", reads("Steve", "Alex"));
		server.run("robot Alex use e2etag <gold><name>");
		assertEquals("Alex in GOLD", reads("Steve", "Alex"));
		server.run("robot Alex use e2enotag");
		assertEquals("nothing", reads("Steve", "Alex"));
		server.run("robot Alex use e2euntag");
		assertEquals("Alex", reads("Steve", "Alex"));

		// What admins did with the game's own commands stays.
		for (String command : List.of("team add e2ered", "team modify e2ered prefix \"[Red] \"", "team modify e2ered color red", "team join e2ered Alex",
				"scoreboard objectives add e2ehearts dummy \"hearts\"", "scoreboard objectives setdisplay below_name e2ehearts",
				"scoreboard players set Alex e2ehearts 7")) server.run(command);
		waitUntil(() -> reads("Steve", "Alex").equals("[Red] Alex in RED | 7 hearts"));
		assertEquals("[Red] Alex in RED | 7 hearts", reads("Alex", "Alex"));
		server.run("robot Alex use e2etag <blue>[VIP] <name>");
		assertEquals("[VIP] Alex in BLUE | 7 hearts", reads("Steve", "Alex"));
		server.run("scoreboard players set Alex e2ehearts 6");
		server.run("robot Alex use e2eside");
		assertEquals("[VIP] Alex in BLUE | 6 hearts", reads("Alex", "Alex"));
		waitUntil(() -> reads("Steve", "Alex").equals("[VIP] Alex in BLUE | 6 hearts"));
		server.run("robot Alex use e2enoside");
		assertEquals("[VIP] Alex in BLUE | 6 hearts", reads("Alex", "Alex"));
		server.run("robot Alex use e2euntag");
		assertEquals("[Red] Alex in RED | 6 hearts", reads("Steve", "Alex"));
		assertEquals("[Red] Alex in RED | 6 hearts", reads("Alex", "Alex"));

		// It goes with the script.
		server.run("robot Alex use e2etag <blue>[VIP] <name>");
		Files.delete(scripts.resolve("Tags.java"));
		server.run("script reload Tags");
		assertEquals("[Red] Alex in RED | 6 hearts", reads("Alex", "Alex"));
		assertEquals("[Red] Alex in RED | 6 hearts", reads("Steve", "Alex"));
		server.run("team remove e2ered");
		server.run("scoreboard objectives remove e2ehearts");
		assertEquals("Alex", reads("Steve", "Alex"));
		server.run("robot Steve leave");
		server.run("robot Alex leave");
		Files.delete(scripts.resolve("Robot.java"));
		server.run("script reload Robot");
	}

	@Test
	@Order(114)
	void librariesWork() throws IOException {
		// It stays there: Windows doesn't delete it while the server uses it.
		HelperPlugin.writeLibraryTo(scripts.resolveSibling("libraries"));
		Files.writeString(scripts.resolveSibling("config.yml"), """
				reload-on-save: false
				libraries:
				- net.objecthunter:exp4j:0.4.8
				- no.such:thing:1
				- exp4j
				""");
		script("Sums", "import e2e.library.Greeter;\nimport net.objecthunter.exp4j.ExpressionBuilder;\n" + """
				public class Sums extends Script {
					@Override
					public void load() {
						log(Greeter.greet("Steve") + " " + new ExpressionBuilder("2 * (3 + 4)").build().evaluate());
						// The server brings these.
						log(org.sqlite.JDBC.class + " " + com.mysql.cj.jdbc.Driver.class + " " + new com.google.gson.JsonObject());
					}
				}
				""");
		server.send("script reload all");
		server.waitFor("Can't get the library no.such:thing:1 (no.such:thing:jar:1 isn't on Maven Central).");
		server.waitFor("Can't get the library exp4j (write it like net.objecthunter:exp4j:0.4.8).");
		server.waitFor("Scripts can use E2ELibrary.jar and exp4j-0.4.8.jar.");
		server.waitFor("[Sums] Hello Steve 14.0");
		server.waitFor("[Sums] class org.sqlite.JDBC class com.mysql.cj.jdbc.Driver {}");
		server.waitFor("]: Reloaded ");
		server.send("script run new net.objecthunter.exp4j.ExpressionBuilder(\"1 + 1\").build().evaluate()");
		server.waitFor("= 2.0");
		Files.delete(scripts.resolve("Sums.java"));
		reloadOnSave(false);
		server.send("script reload all");
		server.waitFor("Scripts can use E2ELibrary.jar.");
		server.waitFor("]: Reloaded ");
	}

	/** It listens to more than 250 events at once, and some of them happen on other threads. */
	@Test
	@Order(104)
	void showsWhichEventsHappen() throws IOException {
		loadRobot();
		server.run("robot Steve join");
		server.run("op Steve");
		server.run("gamemode creative Steve");
		server.run("tp Steve 104.5 -63 104.5 0 90");
		server.run("robot Steve wait");
		server.run("robot Steve use script events");
		List<String> said = new ArrayList<>();
		waitUntil(() -> said.addAll(heard("Steve")) && said.contains("Do something in the game now. For 10 seconds I'll show what happens. A click copies the code for it."));
		server.send("script events");
		server.waitFor("For 10 seconds I'll look at what happens.");
		server.run("robot Steve copied");
		said.clear();

		server.run("robot Steve press left");
		server.run("robot Steve say hello");
		server.run("summon cow 110 -63 110");
		String end = "That's it. These happened too, maybe not because of you:";
		waitUntil(() -> said.addAll(heard("Steve")) && said.contains(end));
		List<String> about = said.subList(0, said.indexOf(end));
		List<String> others = said.subList(said.indexOf(end), said.size());
		for (String event : List.of("PlayerInteractEvent", "BlockBreakEvent", "AsyncChatEvent")) assertEquals(1, Collections.frequency(about, "  " + event), event);
		assertTrue(others.contains("  CreatureSpawnEvent"), others.toString());
		assertTrue(steveCopied().contains("on(BlockBreakEvent.class, event -> {"));
		server.waitFor("These happened:");
		String listening = valueOf("Stream.of(BlockBreakEvent.getHandlerList().getRegisteredListeners()).map(each -> each.getListener().getClass().getName()).toList()");
		assertFalse(listening.contains("EventsCommand"), listening);

		server.run("setblock 104 -64 104 bedrock");
		server.run("kill @e[type=cow]");
		server.run("deop Steve");
		server.run("robot Steve leave");
		Files.delete(scripts.resolve("Robot.java"));
		server.run("script reload Robot");
	}

	private static void steveTalksToBob() {
		server.send("script run resetCooldown(\"bob\", player(\"Steve\"))");
		server.waitFor("Done.");
		server.run("robot Steve touch Bob right");
	}

	/** Without the messages of the game itself. */
	private static List<String> heard(String name) {
		return loggedBy("Robot", server.run("robot " + name + " heard")).stream().map(line -> line.replace(name + " heard ", ""))
				.filter(message -> !message.startsWith("[Server: ") && !message.contains(" has made the advancement ")).toList();
	}

	private static List<String> checks(String robot) {
		return loggedBy("Checks", server.run("robot " + robot));
	}

	/** Again scripts from the docs. The robots don't fall by themselves. */
	@Test
	@Order(116)
	void moreExamplesWork() throws IOException {
		loadRobot();
		for (String name : List.of("Backpack", "Boss", "Perks", "Spleef")) load(name, Examples.all().get(name));
		load("Checks", """
				public class Checks extends Script {
					@Override
					public void load() {
						playerCommand("e2ebag", (player, args) -> log(Stream.of(player.getInventory().getContents()).filter(Objects::nonNull)
								.map(item -> item.getType() + " " + item.getAmount()).sorted().collect(Collectors.joining(", "))));
						playerCommand("e2ewhere", (player, args) -> {
							Location place = player.getLocation();
							log(player.getWorld().getName() + " " + (player.getWorld().getName().equals("world") ? place.getX() : place.getY()) + " on "
									+ place.getBlock().getRelative(BlockFace.DOWN).getType());
						});
						playerCommand("e2emay", (player, args) -> log(Stream.of("perks.glow", "minecraft.command.weather", "minecraft.command.kick",
								"minecraft.command.ban").filter(player::hasPermission).toList() + " " + player.getPlayerListOrder()));
						playerCommand("e2ehold", (player, args) -> player.getInventory().setHeldItemSlot(Integer.parseInt(args[0])));
						// The server doesn't look at the levels of robots by itself.
						playerCommand("e2elevel", (player, args) -> {
							int before = player.getLevel();
							player.setLevel(Integer.parseInt(args[0]));
							new PlayerLevelChangeEvent(player, before, player.getLevel()).callEvent();
						});
						playerCommand("e2efall", (player, args) -> player.teleport(player.getLocation().add(0, -20, 0)));
						playerCommand("e2eheal", (player, args) -> {
							log(player.getHealth());
							player.setHealth(20);
							// Otherwise only the bigger one of two hits counts, when they're at nearly the same time.
							player.setMaximumNoDamageTicks(0);
						});
						on(EntityDamageByEntityEvent.class, EventPriority.MONITOR, event -> {
							if (event.getEntity() instanceof Player) log(plain(event.getDamager().name()) + " took " + event.getDamage());
						});
						playerCommand("e2ehurt", (player, args) -> {
							LivingEntity giant = customMob("giant").all().getFirst();
							giant.damage(Double.parseDouble(args[0]), player);
							log("Zombies: " + player.getWorld().getEntitiesByClass(Zombie.class).size());
						});
					}
				}
				""");
		for (String name : List.of("Alex", "Steve", "Eve")) {
			server.run("robot " + name + " join");
			server.run("clear " + name);
			server.run("tp " + name + " 104.5 -63 104.5 0 90");
		}

		// Two backpacks with other things in them.
		server.run("give Steve bread 3");
		server.run("script item backpack Steve");
		server.run("script item backpack Steve");
		assertEquals(List.of("BREAD 3, CHEST 1, CHEST 1"), checks("Steve use e2ebag"));
		server.run("robot Steve use e2ehold 1");
		server.run("robot Steve press right");
		assertEquals("Backpack | 0", steveSees());
		// The bread fits, the other backpack doesn't. After three rows come the ones of the player.
		server.run("robot Steve click 54 shift");
		server.run("robot Steve click 56 shift");
		server.run("robot Steve press escape");
		assertEquals(List.of("CHEST 1, CHEST 1"), checks("Steve use e2ebag"));
		server.run("robot Steve use e2ehold 2");
		server.run("robot Steve press right");
		server.run("robot Steve click 0 shift");
		server.run("robot Steve press escape");
		assertEquals(List.of("CHEST 1, CHEST 1"), checks("Steve use e2ebag"));
		server.run("robot Steve use e2ehold 1");
		server.run("robot Steve press right");
		server.run("robot Steve click 0 shift");
		server.run("robot Steve press escape");
		assertEquals(List.of("BREAD 3, CHEST 1, CHEST 1"), checks("Steve use e2ebag"));
		server.run("clear Steve");

		// Permissions for levels.
		assertEquals(List.of("[] 0"), checks("Steve use e2emay"));
		assertEquals("red []", typing("Steve", "glow"));
		server.run("robot Steve use e2elevel 10");
		assertEquals(List.of("[perks.glow] 0"), checks("Steve use e2emay"));
		assertTrue(typing("Steve", "glow").startsWith("fits"));
		server.run("robot Steve use e2elevel 30");
		assertEquals(List.of("[perks.glow, minecraft.command.weather] 0"), checks("Steve use e2emay"));
		Files.delete(scripts.resolve("Perks.java"));
		server.run("script reload Perks");
		assertEquals(List.of("[] 0"), checks("Steve use e2emay"));

		load("Ranks", Examples.all().get("Ranks"));
		assertEquals("Steve in GRAY", reads("Alex", "Steve"));
		assertHas(server.run("setrank Steve helper"), "Steve is now: helper");
		assertEquals(List.of("[minecraft.command.kick] 2"), checks("Steve use e2emay"));
		assertEquals("[Helper] Steve in WHITE", reads("Alex", "Steve"));
		server.send("robot Steve say hello");
		server.waitFor("[Helper] Steve: hello");
		server.run("setrank Steve admin");
		assertEquals(List.of("[minecraft.command.weather, minecraft.command.kick, minecraft.command.ban] 3"), checks("Steve use e2emay"));
		assertHas(server.run("setrank Steve king"), "king isn't admin, helper or player.");
		Files.delete(scripts.resolve("Ranks.java"));
		server.run("script reload Ranks");
		assertEquals(List.of("[] 3"), checks("Steve use e2emay"));
		assertEquals("Steve", reads("Alex", "Steve"));

		// Eve leaves in the middle of the game, and Alex falls.
		for (String name : List.of("Alex", "Steve", "Eve")) {
			server.run("tp " + name + " 104.5 -63 104.5 0 90");
			server.run("robot " + name + " heard");
			server.run("robot " + name + " use spleef");
		}
		assertEquals(List.of("Alex is in Spleef (1/20).", "Alex wants to play Spleef. [Join]", "Steve is in Spleef (2/20).",
				"Eve is in Spleef (3/20)."), heard("Alex"));
		waitUntil(() -> checks("Steve use e2ewhere").equals(List.of("spleef 101.0 on SNOW_BLOCK")));
		server.run("robot Steve heard");
		server.run("robot Steve press left");
		assertEquals(List.of("spleef 101.0 on SNOW_BLOCK"), checks("Steve use e2ewhere"));
		waitUntil(() -> {
			server.run("robot Steve press left");
			return checks("Steve use e2ewhere").equals(List.of("spleef 101.0 on AIR"));
		});
		server.run("robot Eve leave");
		server.run("robot Eve returns");
		assertEquals(List.of("world 104.5 on BEDROCK"), checks("Eve use e2ewhere"));
		server.run("robot Eve use spleef");
		assertTrue(heard("Eve").contains("Spleef is running already. Wait until it's over."));
		server.run("robot Alex use e2efall");
		waitUntil(() -> checks("Alex use e2ewhere").equals(List.of("world 104.5 on BEDROCK")));
		waitUntil(() -> checks("Steve use e2ewhere").equals(List.of("world 104.5 on BEDROCK")));
		assertEquals(List.of("DIAMOND 3"), checks("Steve use e2ebag"));
		List<String> said = heard("Eve");
		assertTrue(said.containsAll(List.of("Alex is out.", "Steve wins!")), said.toString());
		server.run("clear Steve");
		server.run("robot Alex leave");
		server.run("robot Eve leave");

		assertHas(server.run("boss now"), "Use /boss here first.");
		server.run("op Steve");
		server.run("robot Steve use boss here");
		server.run("deop Steve");
		server.run("robot Steve heard");
		server.run("boss now");
		assertEquals(List.of("The Giant is here! It's at 104 104."), heard("Steve"));
		waitUntil(() -> steveShown().contains("boss bar The Giant 1.0 GREEN"));
		// Its hands take 8. It takes 4 when it jumps and comes down again, and that's 3 in an easy world.
		waitUntil(() -> {
			server.run("robot Steve use e2eheal");
			return server.allLines().stream().anyMatch(line -> line.contains("[Checks] The Giant took 3.0"));
		});
		server.run("gamemode creative Steve");
		assertEquals(List.of("Zombies: 1"), checks("Steve use e2ehurt 250"));
		waitUntil(() -> heard("Steve").contains("The Giant calls for help!"));
		assertEquals(List.of("Zombies: 6"), checks("Steve use e2ehurt 0"));
		server.run("robot Steve use e2ehurt 1000");
		waitUntil(() -> checks("Steve use e2ebag").stream().anyMatch(bag -> bag.contains("NETHERITE_INGOT 1")));
		List<String> end = heard("Steve");
		assertTrue(end.contains("The Giant is dead!") && end.getLast().matches("1\\. Steve \\(\\d+ damage\\)"), end.toString());
		server.run("gamemode survival Steve");
		server.run("minecraft:kill @e[type=zombie]");
		server.run("clear Steve");
		server.run("robot Steve use e2elevel 0");
		server.run("robot Steve leave");
		for (String name : List.of("Backpack", "Boss", "Spleef", "Checks", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
		for (String name : List.of("Backpack", "Boss", "Ranks", "Spleef")) Files.delete(scripts.resolveSibling("settings").resolve(name + ".yml"));
	}

	@Test
	@Order(117)
	void moneyIsOurOwnOrThatOfAnotherPlugin() throws IOException {
		loadRobot();
		load("Money", Examples.all().get("Money"));
		server.run("robot Steve join");
		server.run("robot Alex join");
		// The ones who are here for the first time got something.
		server.send("script run vars.delete(\"money\")");
		waitUntil(() -> valueOf("vars.has(\"money\")").equals("false"));
		heard("Steve");
		heard("Alex");
		assertHas(server.run("givemoney Steve 1250"), "Steve has $1,250 now.");
		server.run("robot Steve use pay Alex 50");
		server.run("robot Steve use pay Alex 1201");
		server.run("robot Steve use pay Alex -5");
		server.run("robot Steve use bal");
		List<String> steve = heard("Steve");
		assertHas(steve, "You gave Alex $50.");
		assertHas(steve, "You only have $1,200.");
		assertHas(steve, "You have $1,200");
		assertHas(heard("Alex"), "Steve gave you $50.");
		List<String> richest = server.run("baltop");
		assertHas(richest, "1. Steve $1,200");
		assertHas(richest, "2. Alex $50");
		assertEquals("$1,200", valueOf("placeholders(player(\"Steve\"), \"%script_money%\")"));

		load("Dollars", """
				import java.lang.reflect.Proxy;
				import net.milkbowl.vault.economy.Economy;
				import net.milkbowl.vault.economy.EconomyResponse;
				import org.bukkit.plugin.ServicePriority;

				public class Dollars extends Script {
					private final Map<Object, Double> accounts = new HashMap<>();
					private Object economy;

					@Override
					public void load() {
						economy = Proxy.newProxyInstance(Economy.class.getClassLoader(), new Class<?>[] {Economy.class}, (me, method, args) -> {
							Object id = args != null && args[0] instanceof OfflinePlayer player ? player.getUniqueId() : null;
							return switch (method.getName()) {
								case "isEnabled" -> true;
								case "getName" -> "Dollars";
								case "hasAccount" -> true;
								case "getBalance" -> accounts.getOrDefault(id, 7.0);
								case "has" -> accounts.getOrDefault(id, 7.0) >= (double) args[1];
								case "depositPlayer" -> change(id, (double) args[1]);
								case "withdrawPlayer" -> change(id, -(double) args[1]);
								case "format" -> "\u00a7a" + args[0] + " Dollars";
								default -> null;
							};
						});
						Bukkit.getServicesManager().register(Economy.class, (Economy) economy, plugin(), ServicePriority.Normal);
					}

					private EconomyResponse change(Object id, double amount) {
						accounts.put(id, accounts.getOrDefault(id, 7.0) + amount);
						return new EconomyResponse(amount, accounts.get(id), EconomyResponse.ResponseType.SUCCESS, null);
					}

					@Override
					public void unload() {
						Bukkit.getServicesManager().unregister(Economy.class, economy);
					}
				}
				""");
		server.run("robot Steve use pay Alex 3");
		assertHas(heard("Steve"), "You gave Alex 3.0 Dollars.");
		assertHas(server.run("givemoney Alex 1"), "Alex has 11.0 Dollars now.");
		assertEquals("<green>4.0 Dollars</green>", valueOf("money(player(\"Steve\"))"));
		server.run("script disable Dollars");
		assertEquals("$1,200", valueOf("money(player(\"Steve\"))"));

		server.run("robot Steve leave");
		server.run("robot Alex leave");
		server.run("script run vars.delete(\"money\")");
		for (String name : List.of("Money", "Robot")) server.run("script disable " + name);
		for (String name : List.of("Money", "Dollars", "Robot")) Files.delete(scripts.resolve("-" + name + ".java"));
		Files.delete(scripts.resolveSibling("settings").resolve("Money.yml"));
	}

	/** Bukkit refuses the ones that need more when they don't get the right thing. */
	@Test
	@Order(118)
	void everyParticleShowsOrSaysWhatItNeeds() throws IOException {
		int before = server.allLines().size();
		load("Dots", """
				public class Dots extends Script {
					@Override
					public void load() {
						Location place = world("world").getSpawnLocation();
						for (Particle particle : Particle.values()) {
							try {
								particles(particle, place);
								log(particle + " shows");
							} catch (IllegalArgumentException e) {
								log(e.getMessage());
							}
						}
						particles("#ff5555", sphere(place, 2, 50));
						log("the ball shows");
					}
				}
				""");
		List<String> lines = loggedBy("Dots", server.allLines().subList(before, server.allLines().size()));
		assertEquals(lines.size(), lines.stream().filter(line -> line.endsWith(" shows") || line.contains(" also needs a") || line.startsWith("For DUST ")).count(), lines::toString);
		assertTrue(lines.containsAll(List.of("FLAME shows", "FLASH shows", "DRAGON_BREATH shows", "SHRIEK shows", "EFFECT shows", "the ball shows")), lines::toString);
		Files.delete(scripts.resolve("Dots.java"));
		server.run("script reload Dots");
	}

	@Test
	@Order(119)
	void playersChangeSkinsAndServers() throws IOException {
		loadRobot();
		server.run("robot Steve join");
		server.run("robot Alex join");
		load("Faces", """
				import com.destroystokyo.paper.profile.PlayerProfile;
				import com.destroystokyo.paper.profile.ProfileProperty;

				public class Faces extends Script {
					@Override
					public void load() {
						// Robots have no skin by themselves.
						PlayerProfile look = player("Alex").getPlayerProfile();
						look.setProperty(new ProfileProperty("textures", "QWxleA=="));
						player("Alex").setPlayerProfile(look);
						command("e2elike", (sender, args) -> skin(player("Steve"), "Alex"));
						command("e2eown", (sender, args) -> resetSkin(player("Steve")));
						command("e2ehub", (sender, args) -> sendToServer(player("Steve"), "lobby"));
					}
				}
				""");
		assertEquals("nothing", alexSees("Steve"));
		assertEquals("QWxleA==", alexSees("Alex"));
		server.run("e2elike");
		waitUntil(() -> alexSees("Steve").equals("QWxleA=="));
		server.run("e2eown");
		assertEquals("nothing", alexSees("Steve"));
		server.run("e2elike");
		waitUntil(() -> alexSees("Steve").equals("QWxleA=="));

		server.run("robot Steve shown");
		server.run("e2ehub");
		// That's how it is when someone joins.
		assertEquals(List.of(), loggedBy("Robot", server.run("robot Steve shown")));
		server.run("robot Steve proxy");
		waitUntil(() -> loggedBy("Robot", server.run("robot Steve shown")).contains("Steve shown to the proxy: Connect lobby"));

		Files.delete(scripts.resolve("Faces.java"));
		server.run("script reload Faces");
		assertEquals("nothing", alexSees("Steve"));
		for (String name : List.of("Steve", "Alex")) server.run("robot " + name + " leave");
		Files.delete(scripts.resolve("Robot.java"));
		server.run("script reload Robot");
	}

	/** Which skin someone has in Alex's game. */
	private static String alexSees(String who) {
		return loggedBy("Robot", server.run("robot Alex face " + who)).getFirst().replace("Alex face of " + who + " ", "");
	}

	@Test
	@Order(121)
	void gamesHaveRounds() throws IOException {
		loadRobot();
		load("Games", """
				public class Games extends Script {
					private final World world = world("world");
					private final Game game = game("Test", 3, 3).countdown(seconds(1))
							.lobby(new Location(world, 120.5, -63, 120.5)).watchFrom(new Location(world, 120.5, -50, 120.5));
					private final Game battle = game("Battle", 3, 3).countdown(0).teams("Red", "Blue");

					@Override
					public void load() {
						playerCommand("e2ejoin", (player, args) -> game.join(player));
						playerCommand("e2eleave", (player, args) -> game.leave(player));
						playerCommand("e2ebattle", (player, args) -> battle.join(player));
						playerCommand("e2erespawn", (player, args) -> player.spigot().respawn());
						playerCommand("e2estate", (player, args) -> log(state(player)));
						game.onStart(() -> {
							for (Player player : game.players()) {
								log("start " + state(player));
								player.give(item("GOLDEN_SWORD"));
								player.setLevel(50);
							}
						});
						game.onOut(player -> log(player.getName() + " is out"));
						game.onWin(player -> {
							log("winner " + state(player));
							player.give(item("DIAMOND"));
							player.giveExpLevels(2);
							effect(player, PotionEffectType.GLOWING, minutes(1));
							player.damage(5);
							Block block = world.getBlockAt(122, -60, 122);
							block.setType(Material.BARREL);
							log("barrel " + player.openInventory(((Barrel) block.getState()).getInventory()));
							block.setType(Material.AIR);
							Player eve = player("Eve");
							log("watches " + state(eve));
							eve.give(item("PAPER"));
							eve.setLevel(6);
							pause(seconds(1));
							log("waited " + state(player));
						});
						game.onEnd(() -> log("end"));

						battle.onStart(() -> {
							log("battle " + battle.players().size());
							String big = battle.team("Red").size() == 2 ? "Red" : "Blue";
							Player one = battle.team(big).getFirst();
							Player friend = battle.team(big).getLast();
							Player enemy = battle.team(big.equals("Red") ? "Blue" : "Red").getFirst();
							friend.damage(4, one);
							enemy.damage(4, one);
							log("friend " + friend.getHealth() + ", enemy hurt " + (enemy.getHealth() < 20));
							battle.end();
						});
					}

					private String state(Player player) {
						List<String> items = Stream.of(player.getInventory().getContents()).filter(Objects::nonNull).map(item -> item.getType() + "").toList();
						return player.getName() + " " + items + " " + player.getLevel() + " " + player.getGameMode() + " " + player.getHealth() + " "
								+ player.getX() + " " + player.getY() + " " + player.getActivePotionEffects().stream().map(effect -> effect.getType().getKey().getKey()).toList();
					}
				}
				""");
		List<String> names = List.of("Steve", "Alex", "Eve");
		for (String name : names) {
			server.run("robot " + name + " join");
			server.run("clear " + name);
			server.run("give " + name + " bread");
			server.run("experience set " + name + " 5 levels");
			server.run("tp " + name + " 104.5 -63 104.5 0 90");
			server.run("robot " + name + " heard");
		}
		// Nothing hurts them in the first moments.
		server.send("script run steps(() -> { pause(ticks(80)); log(\"waited\"); })");
		server.waitFor("[run] waited");
		heard("Steve");
		for (String name : names) server.run("robot " + name + " use e2ejoin");
		String own = " [BREAD] 5 SURVIVAL 20.0 104.5 -63.0 []";
		String fresh = " [] 0 SURVIVAL 20.0 120.5 -63.0 []";
		waitUntil(() -> server.allLines().stream().anyMatch(line -> line.contains("[Games] start Eve")));
		assertHas(server.allLines(), "[Games] start Steve" + fresh);
		assertHas(server.allLines(), "[Games] start Eve" + fresh);
		assertEquals(List.of("Steve is in Test (1/3).", "Alex is in Test (2/3).", "Eve is in Test (3/3)."), heard("Steve"));
		assertEquals(List.of("Steve [GOLDEN_SWORD] 50 SURVIVAL 20.0 120.5 -63.0 []"), loggedBy("Games", server.run("robot Steve use e2estate")));

		assertEquals(List.of("Eve is out"), loggedBy("Games", server.run("kill Eve")));
		server.run("robot Eve use e2erespawn");
		assertEquals(List.of("Eve [] 0 SPECTATOR 20.0 120.5 -50.0 []"), loggedBy("Games", server.run("robot Eve use e2estate")));
		List<String> end = loggedBy("Games", server.run("robot Alex use e2eleave"));
		assertEquals(List.of("Alex is out", "winner Steve [] 5 SURVIVAL 20.0 120.5 -63.0 []", "barrel null",
				"watches Eve [] 5 SPECTATOR 20.0 120.5 -50.0 []"), end);
		assertEquals(List.of("Alex" + own), loggedBy("Games", server.run("robot Alex use e2estate")));
		server.waitFor("[Games] waited Steve [DIAMOND] 7 SURVIVAL 20.0 120.5 -63.0 [glowing]");
		server.waitFor("[Games] end");
		assertEquals(List.of("Eve [BREAD, PAPER] 6 SURVIVAL 20.0 104.5 -63.0 []"), loggedBy("Games", server.run("robot Eve use e2estate")));
		assertEquals(List.of("Steve [BREAD, DIAMOND] 7 SURVIVAL 20.0 104.5 -63.0 [glowing]"), loggedBy("Games", server.run("robot Steve use e2estate")));

		// Eve can't be hurt right after her respawn, and nobody knows who's in which team.
		server.send("script run steps(() -> { pause(ticks(80)); log(\"waited again\"); })");
		server.waitFor("[run] waited again");
		for (String name : names) server.send("robot " + name + " use e2ebattle");
		server.waitFor("[Games] battle 3");
		server.waitFor("[Games] friend 20.0, enemy hurt true");
		assertEquals(List.of("Alex" + own), loggedBy("Games", server.run("robot Alex use e2estate")));

		// The end of the script is also the end of its games.
		for (String name : names) server.run("robot " + name + " use e2ejoin");
		server.waitFor("[Games] start Eve");
		Files.delete(scripts.resolve("Games.java"));
		assertEquals(List.of("end"), loggedBy("Games", server.run("script reload Games")));
		assertEquals("[104.5, 104.5, 104.5]", valueOf("players().stream().map(Player::getX).toList()"));
		assertEquals("[5, 6, 7]", valueOf("players().stream().map(Player::getLevel).sorted().toList()"));
		for (String name : names) {
			server.run("clear " + name);
			server.run("experience set " + name + " 0 levels");
			server.run("robot " + name + " leave");
		}
		Files.delete(scripts.resolve("Robot.java"));
		server.run("script reload Robot");
	}

	@Test
	@Order(122)
	void playersGetAResourcePack() throws Exception {
		Path folder = scripts.resolveSibling("pack");
		loadRobot();
		reloadOnSave(true);
		reloadAll();
		server.run("robot Steve join");
		server.run("robot Steve shown");

		image(folder.resolve("ruby.png"), 16, 16);
		image(folder.resolve("suit.png"), 64, 32);
		Files.writeString(folder.resolve("tada.ogg"), "OggS ...");
		server.waitFor("The resource pack for players is ready: 3 files, ");
		List<String> shown = new ArrayList<>();
		waitUntil(() -> shown.addAll(steveShown()));
		String port = valueOf("Bukkit.getPort()");
		assertEquals(1, shown.size(), shown.toString());
		String[] told = after("pack ", shown.getFirst()).split(" ");
		assertEquals("http://localhost:" + port + "/script.java/" + told[1] + ".zip", told[0]);
		assertEquals(told[1], sha1(download(told[0]).body()));
		assertEquals(404, download("http://localhost:" + port + "/").statusCode());

		script("Gems", """
				public class Gems extends Script {
					@Override
					public void load() {
						ScriptItem suit = customItem("e2esuit", item(Material.PAPER, "Suit")).texture("suit.png").wearable(EquipmentSlot.CHEST).armor("suit.png");
						ScriptItem boots = customItem("e2eboots", item(Material.IRON_BOOTS, "Boots")).armor("suit.png");
						ItemStack sword = texture(item(Material.IRON_SWORD, "Ruby"), "ruby.png");
						playerCommand("e2egems", (player, args) -> {
							sound(player, "tada.ogg");
							sound(player.getLocation(), "tada.ogg", 2, 0.5);
							player.getInventory().setChestplate(suit.item());
							for (ItemStack item : List.of(sword, suit.item(), boots.item())) {
								ItemMeta meta = item.getItemMeta();
								String worn = meta.hasEquippable() ? meta.getEquippable().getSlot() + " " + meta.getEquippable().getModel() : "not worn";
								log(item.getType() + " " + meta.getItemModel() + " " + worn);
							}
							send(player, icon("ruby.png") + "5");
							menu(background("suit.png") + "Shop", 1).open(player);
						});
					}
				}
				""");
		server.waitFor("Loaded Gems in ");
		List<String> lines = loggedBy("Gems", server.run("robot Steve use e2egems"));
		assertEquals(List.of("IRON_SWORD script.java:held/ruby not worn", "PAPER script.java:flat/suit CHEST script.java:suit"), lines.subList(0, 2));
		assertTrue(lines.get(2).endsWith(" FEET script.java:suit"), lines.toString());
		assertEquals(List.of("Steve sounds script.java:tada 1.0 1.0 with me", "Steve sounds script.java:tada 2.0 0.5"),
				loggedBy("Robot", server.run("robot Steve sounds")));
		assertHas(loggedBy("Robot", server.run("robot Steve heard")), "Steve heard \uE0005");
		assertTrue(steveSees().startsWith("\uE003\uE002\uE004Shop"));

		List<String> about = server.run("script pack");
		assertHas(about, "The resource pack for players has 3 files, ");
		assertHas(about, "They download it from " + told[0]);
		server.waitFor("The server tried that itself, and it works.");

		// Someone who really joins gets it before they're in the world.
		server.send("robot Eve connects");
		server.waitFor("Eve downloaded " + told[0] + ", and it fits");
		server.waitFor("Eve is in the world");
		assertEquals("SUCCESSFULLY_LOADED", valueOf("player(\"Eve\").getResourcePackStatus()"));
		server.send("robot Eve disconnects");
		server.waitFor("Eve left the game");
		server.send("robot Eve connects no");
		server.waitFor("Eve doesn't want " + told[0]);
		server.waitFor("Eve is in the world");
		server.send("robot Eve disconnects");
		server.waitFor("Eve left the game");

		// The list of servers asks on the same port.
		assertTrue(status(Integer.parseInt(port)).contains("\"players\""));

		// It can also have its own port.
		Path config = scripts.resolveSibling("config.yml");
		String before = Files.readString(config);
		int own;
		try (ServerSocket free = new ServerSocket(0)) {
			own = free.getLocalPort();
		}
		server.run("robot Steve leave");
		Files.writeString(config, before + "web-port: " + own + "\npack-required: true\n");
		reloadAll();
		server.run("robot Steve join");
		String other = "http://localhost:" + own + "/script.java/" + told[1] + ".zip";
		assertHas(steveShown(), "pack " + other + " " + told[1] + " required");
		assertEquals(told[1], sha1(download(other).body()));
		server.run("robot Steve leave");
		Files.writeString(config, before);
		reloadAll();
		server.run("robot Steve join");
		assertThrows(ConnectException.class, () -> download(other));
		assertEquals(200, download(told[0]).statusCode());

		assertHas(steveShown(), "pack " + told[0] + " " + told[1]);
		for (String name : List.of("ruby.png", "suit.png", "tada.ogg")) Files.delete(folder.resolve(name));
		server.waitFor("There's no resource pack for players any more.");
		waitUntil(() -> steveShown().contains("no pack"));
		server.run("robot Steve leave");
		for (String name : List.of("Gems", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		reloadOnSave(false);
		reloadAll();
	}

	/** Mobs, NPCs and other things that look like a project of Blockbench. */
	@Test
	@Order(125)
	void mobsHave3dModels() throws Exception {
		loadRobot();
		Path model = Files.createDirectories(scripts.resolveSibling("pack")).resolve("robot.bbmodel");
		Files.write(model, FakeProject.robot().bytes());
		reloadAll();
		String code = """
				public class Golems extends Script {
					private final World world = world("world");
					private final Location place = new Location(world, 104.5, -63, 104.5);
					private ScriptMob<Zombie> golem;
					private Npc guard;

					@Override
					public void load() {
						golem = customMob("e2egolem", Zombie.class, "<gold>Golem", zombie -> zombie.getEquipment().setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD)))
								.health(40).model("robot.bbmodel");
						playerCommand("e2egolem <do>", (player, args) -> steps(() -> run(player, args[0])));
					}

					private void run(Player player, String what) {
						Zombie zombie = golem.all().isEmpty() ? null : golem.all().getFirst();
						switch (what) {
							case "spawn" -> {
								zombie = golem.spawn(place);
								pause(4);
								log(look(zombie) + ", " + parts(world).stream().filter(each -> each.getTrackedBy().contains(player)).count() + " seen");
							}
							case "walk" -> {
								UUID before = seat(world).getUniqueId();
								zombie.getPathfinder().moveTo(place.clone().add(8, 0, 0));
								pause(30);
								// Sometimes it has other ideas where to go.
								log("moved " + (zombie.getLocation().distance(place) > 0.5) + ", same seat " + before.equals(seat(world).getUniqueId())
										+ ", near " + (seat(world).getLocation().distance(zombie.getLocation()) < 1));
								log("arms " + (turned(3) + turned(4) > 5));
								zombie.getPathfinder().stopPathfinding();
							}
							case "attack" -> {
								player.setGameMode(GameMode.SURVIVAL);
								zombie.attack(player);
								player.setGameMode(GameMode.CREATIVE);
								pause(5);
								log("arm " + (turned(4) > 50));
							}
							case "animate" -> {
								animate(zombie, "wave");
								pause(10);
								log("other arm " + (turned(3) > 100));
							}
							case "hurt" -> {
								zombie.damage(1);
								pause(3);
								String red = colors();
								pause(12);
								log(red + " " + colors());
							}
							case "travel" -> {
								zombie.teleport(place.clone().add(40, 0, 0));
								pause(4);
								log(look(zombie));
								Location nether = world("world_nether").getSpawnLocation();
								nether.getChunk().setForceLoaded(true);
								zombie.teleport(nether);
								pause(4);
								zombie = golem.all().getFirst();
								log(parts(world).size() + " left, " + look(zombie));
								zombie.teleport(place);
								nether.getChunk().setForceLoaded(false);
								pause(4);
							}
							case "die" -> {
								zombie.setHealth(0);
								pause(25);
								log(golem.all().size() + " golems, " + zombie.isValid() + ", " + parts(world).size() + " parts");
								pause(20);
								log(parts(world).size() + " parts");
							}
							case "guard" -> {
								guard = npc(place, "Guard").model("robot.bbmodel").size(2).onClick(clicker -> log("clicked by " + clicker.getName()));
								pause(4);
								log(look(guard.entity()) + ", scale " + seat(world).getPassengers().stream().filter(ItemDisplay.class::isInstance)
										.map(each -> ((ItemDisplay) each).getTransformation().getScale().x).distinct().toList());
							}
							case "windmill" -> {
								guard.remove();
								log(parts(world).size() + " parts");
								model(place, "robot.bbmodel").onClick(clicker -> log("windmill clicked by " + clicker.getName()));
								pause(4);
								log(parts(world).size() + " parts");
							}
							case "pet" -> {
								Wolf pet = customMob("e2epet", Wolf.class, "").model("robot.bbmodel").size(0.5).spawn(place);
								pause(4);
								log(high(pet));
								pet.getAttribute(Attribute.SCALE).setBaseValue(2);
								pause(4);
								log(high(pet) + ", scale " + parts(world).stream().filter(each -> pet.getLocation().distance(each.getLocation()) < 1)
										.map(each -> each.getTransformation().getScale().x).distinct().sorted().toList());
								pet.remove();
							}
							case "look" -> log(look(zombie));
							case "clear" -> golem.all().forEach(Entity::remove);
						}
					}

					private static List<Display> parts(World world) {
						return List.copyOf(world.getEntitiesByClass(Display.class));
					}

					/** What the others ride on. */
					private static Entity seat(World world) {
						return parts(world).stream().filter(each -> !each.getPassengers().isEmpty()).findFirst().orElse(null);
					}

					private static String look(Entity mob) {
						ItemMeta held = ((LivingEntity) mob).getEquipment().getItemInMainHand().getItemMeta();
						Entity seat = seat(mob.getWorld());
						return (mob.isInvisible() ? "invisible" : "visible") + (held == null ? "" : " with " + (held.hasItemModel() ? held.getItemModel() : "a sword"))
								+ ", " + (seat == null ? "no seat" : seat.getPassengers().size() + " riders, "
								+ seat.getPassengers().stream().filter(each -> each.getLocation().distance(seat.getLocation()) < 0.01 && !each.isPersistent()).count() + " there, "
								+ Math.round(seat.getLocation().distance(mob.getLocation()) * 10) / 10.0 + " above")
								+ ", " + high(mob);
					}

					private static String high(Entity mob) {
						return Math.round(mob.getHeight() * 100) / 100.0 + " high";
					}

					private ItemDisplay bone(int number) {
						return (ItemDisplay) seat(world).getPassengers().get(number);
					}

					/** How many degrees a bone is turned compared to the legs. */
					private double turned(int number) {
						double angle = Math.toDegrees(bone(0).getTransformation().getLeftRotation().conjugate().mul(bone(number).getTransformation().getLeftRotation()).angle());
						return Math.min(angle, 360 - angle);
					}

					private String colors() {
						return bone(0).getItemStack().getItemMeta().hasCustomModelDataComponent() ? "red" : "normal";
					}
				}
				""";
		load("Golems", code);
		server.run("robot Steve join");
		server.run("gamemode creative Steve");
		server.run("tp Steve 104.5 -63 100.5");
		server.run("script run later(15, () -> log(\"loaded\"))");
		server.waitFor("[run] loaded");
		server.run("minecraft:kill @e[type=!player]");

		String usual = "invisible with minecraft:air, 6 riders, 6 there, 0.5 above, 1.95 high";
		assertEquals(usual + ", 7 seen", golem("spawn", 1).getFirst());
		assertEquals(List.of("moved true, same seat true, near true", "arms true"), golem("walk", 2));
		assertEquals(List.of("arm true"), golem("attack", 1));
		assertEquals(List.of("other arm true"), golem("animate", 1));
		assertEquals(List.of("red normal"), golem("hurt", 1));
		assertEquals(List.of(usual, "0 left, " + usual), golem("travel", 2));

		// The mob is still there after a reload, also when the script changes its mind about the model.
		server.send("script reload Golems");
		server.waitFor("Reloaded Golems");
		server.run("script run later(5, () -> log(\"ready\"))");
		server.waitFor("[run] ready");
		assertEquals(List.of(usual), golem("look", 1));
		load("Golems", code.replaceFirst("\\.model\\(\"robot.bbmodel\"\\)", ""));
		assertEquals(List.of("visible with a sword, no seat, 1.95 high"), golem("look", 1));
		load("Golems", code);
		server.run("script run later(5, () -> log(\"ready\"))");
		server.waitFor("[run] ready");
		assertEquals(List.of("0 golems, false, 6 parts", "0 parts"), golem("die", 2));

		assertEquals(List.of("invisible, 6 riders, 6 there, 0.5 above, 4.0 high, scale [2.0]"), golem("guard", 1));
		assertEquals(List.of("clicked by Steve"), loggedBy("Golems", server.run("robot Steve touch Guard right")));
		assertEquals(List.of("0 parts", "6 parts"), golem("windmill", 2));
		assertEquals(List.of("windmill clicked by Steve"), loggedBy("Golems", server.run("robot Steve touch interaction right")));
		assertEquals(List.of("1.0 high", "4.0 high, scale [1.0, 2.0]"), golem("pet", 2));
		assertHas(server.run("script info Golems"), "1 3D model");

		server.run("robot Steve leave");
		for (Path each : List.of(scripts.resolve("Golems.java"), scripts.resolve("Robot.java"), model)) Files.delete(each);
		reloadAll();
		assertEquals("0", valueOf("world(\"world\").getEntitiesByClass(Display.class).size()"));
	}

	/** Lets Steve do something with the golem, and waits until it said that many things about it. */
	private static List<String> golem(String what, int lines) {
		int before = loggedBy("Golems", server.allLines()).size();
		server.send("robot Steve use e2egolem " + what);
		waitUntil(() -> loggedBy("Golems", server.allLines()).size() >= before + lines);
		return lastOf("Golems", lines);
	}

	/** For players they're like real ones, and those are right there to compare. */
	@Test
	@Order(125)
	void scriptsHaveTheirOwnBlocks() throws Exception {
		loadRobot();
		load("Rocks", """
				public class Rocks extends Script {
					private final World world = world("world");
					private final Block spot = world.getBlockAt(162, -62, 160);
					private final Map<Material, ScriptBlock> likes = new LinkedHashMap<>();
					private ScriptBlock ruby;
					private ScriptBlock vault;
					private ScriptBlock oven;
					private int broken;
					private List<String> inEvent = List.of();

					@Override
					public void load() {
						ruby = customBlock("e2eruby", "minecraft:redstone_block", "<red>Ruby ore").like(Material.DIAMOND_ORE)
								.drops(item(Material.DIAMOND, "<red>Gem")).xp(5)
								.onPlace((player, block) -> log("placed at " + where(block)));
						vault = customBlock("e2evault", "minecraft:iron_block").like(Material.OBSIDIAN);
						oven = customBlock("e2eoven", "minecraft:furnace_side").top("minecraft:furnace_top").front("minecraft:furnace_front")
								.onClick((player, block, event) -> {
									log("clicked at " + where(block) + " with " + event.getHand());
									block.setType(Material.AIR);
								})
								.onStep((player, block) -> log("stepped on " + where(block)));
						for (Material like : List.of(Material.DIAMOND_ORE, Material.OAK_PLANKS, Material.SAND, Material.SLIME_BLOCK, Material.STONE,
								Material.COBWEB, Material.WHITE_WOOL, Material.BEDROCK)) {
							likes.put(like, customBlock("e2e" + like, "minecraft:stone").like(like));
						}
						on(BlockBreakEvent.class, event -> broken = Bukkit.getCurrentTick());
						// Some scripts put things right into the inventory there.
						on(BlockDropItemEvent.class, event -> inEvent = event.getItems().stream().map(drop -> plain(drop.getItemStack().effectiveName())).sorted().toList());
						playerCommand("e2erocks <do>", (player, args) -> {
							switch (args[0]) {
								case "ruby", "oven" -> {
									for (EquipmentSlot hand : List.of(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)) {
										player.getInventory().setItem(hand, customBlock("e2e" + args[0]).item(5));
									}
								}
								case "look" -> log(IntStream.range(160, 165).mapToObj(x -> name(world.getBlockAt(x, -63, 160))).toList() + " "
										+ name(world.getBlockAt(162, -62, 160)) + ", " + player.getInventory().getItemInMainHand().getAmount() + " "
										+ player.getInventory().getItemInOffHand().getAmount());
								case "front" -> log(world.getBlockAt(162, -63, 160).getBlockData().equals(oven.data(BlockFace.WEST)));
								case "dig" -> steps(this::compare);
								case "drops" -> steps(() -> drops(player));
								case "explode" -> steps(this::explode);
								case "push" -> steps(this::push);
								case "world" -> makeWorld();
								case "pick" -> {
									player.getInventory().clear();
									if (player.getGameMode() == GameMode.SURVIVAL) player.getInventory().setItem(20, ruby.item(7));
									ruby.place(spot);
								}
								case "hand" -> log(ruby.is(player.getInventory().getItemInMainHand()) + " " + player.getInventory().getItemInMainHand().getAmount());
								case "build" -> build();
								case "count" -> count();
								case "clear" -> area(world, 155, -63, 155, 185, -50, 165).fill(Material.AIR);
							}
						});
					}

					private static String where(Block block) {
						return block.getX() + " " + block.getY() + " " + block.getZ();
					}

					private static String name(Block block) {
						ScriptBlock own = customBlock(block);
						return own == null ? block.getType().toString() : own.is(block) ? plain(own.item().effectiveName()) : "?";
					}

					/** How many ticks it takes Steve to break the block, or -1 when it takes too long. */
					private int dig(String tool) {
						player("Steve").getInventory().setItemInMainHand(tool.equals("hand") ? null : item(tool));
						broken = 0;
						int start = Bukkit.getCurrentTick() + 1;
						later(1, () -> console("robot Steve block left 162 -62 160 west"));
						pauseUntil(() -> broken > 0 || Bukkit.getCurrentTick() > start + 100);
						return broken == 0 ? -1 : broken - start;
					}

					private void compare() {
						List<String> all = new ArrayList<>();
						// Sand would fall down.
						spot.getRelative(BlockFace.DOWN).setType(Material.STONE);
						for (String line : List.of("DIAMOND_ORE iron_pickaxe", "DIAMOND_ORE golden_pickaxe", "DIAMOND_ORE diamond_pickaxe[enchantments={efficiency:5}]",
								"OAK_PLANKS hand", "OAK_PLANKS diamond_axe", "SAND hand", "SLIME_BLOCK hand", "STONE wooden_pickaxe", "COBWEB shears",
								"COBWEB iron_sword", "WHITE_WOOL shears", "BEDROCK diamond_pickaxe")) {
							String[] words = line.split(" ");
							spot.setType(Material.valueOf(words[0]));
							int real = dig(words[1]);
							likes.get(Material.valueOf(words[0])).place(spot);
							int own = dig(words[1]);
							// Paper doesn't count ticks for this, but looks at the clock. So each of them can be one off.
							if (Math.abs(real - own) > 2) log("different: " + line + " takes " + real + " and " + own);
							all.add(own + "");
						}
						spot.setType(Material.AIR);
						lying();
						log("ticks " + String.join(" ", all));
					}

					private String lying() {
						String found = world.getEntitiesByClass(Item.class).stream().map(item -> item.getItemStack().getAmount() + " " + plain(item.getItemStack().effectiveName()))
								.sorted().toList() + " " + world.getEntitiesByClass(ExperienceOrb.class).stream().mapToInt(orb -> orb.getExperience() * orb.getCount()).sum() + " XP";
						for (Entity each : world.getEntitiesByClasses(Item.class, ExperienceOrb.class)) each.remove();
						return found;
					}

					private void drops(Player player) {
						for (String tool : List.of("iron_pickaxe", "golden_pickaxe", "iron_pickaxe[enchantments={silk_touch:1,efficiency:5}]")) {
							ruby.place(spot);
							dig(tool);
							log(lying());
						}
						Set<String> lucky = new TreeSet<>();
						for (int i = 0; i < 40; i++) {
							ruby.place(spot);
							dig("iron_pickaxe[enchantments={fortune:3,efficiency:5}]");
							for (Item gem : world.getEntitiesByClass(Item.class)) {
								if (!gem.getLocation().getBlock().equals(spot)) lucky.add("in another place: " + gem.getX() + " " + gem.getY() + " " + gem.getZ());
							}
							lucky.add(lying());
						}
						log(lucky);
						vault.place(spot);
						dig("netherite_pickaxe[enchantments={efficiency:5}]");
						log(lying());
						ruby.place(spot);
						console("setblock 162 -62 160 air destroy");
						log(lying());
						// This falls off when the block is gone.
						ruby.place(spot);
						spot.getRelative(BlockFace.UP).setType(Material.TORCH);
						dig("iron_pickaxe");
						log(lying() + " " + inEvent);
						player.setGameMode(GameMode.CREATIVE);
						ruby.place(spot);
						dig("hand");
						log(name(spot) + " " + lying());
						player.setGameMode(GameMode.SURVIVAL);
					}

					private void explode() {
						for (boolean isTnt : List.of(false, true)) {
							Block soft = world.getBlockAt(180, -62, 160);
							Block tough = world.getBlockAt(180, -62, 162);
							Block stone = world.getBlockAt(182, -62, 160);
							ruby.place(soft);
							vault.place(tough);
							stone.setType(Material.DIRT);
							Location middle = new Location(world, 181.5, -61.5, 161.5);
							if (isTnt) world.spawn(middle, TNTPrimed.class, tnt -> tnt.setFuseTicks(1));
							else world.createExplosion(middle, 4);
							pause(5);
							log(name(soft) + " " + name(tough) + " " + name(stone) + " " + lying());
						}
					}

					private void push() {
						Block piston = world.getBlockAt(170, -62, 160);
						Block power = piston.getRelative(BlockFace.WEST);
						Block front = piston.getRelative(BlockFace.EAST);
						Block next = front.getRelative(BlockFace.EAST);
						for (ScriptBlock block : List.of(ruby, vault, oven)) {
							piston.setBlockData(Bukkit.createBlockData("sticky_piston[facing=east]"));
							block.place(front);
							power.setType(Material.REDSTONE_BLOCK);
							pause(5);
							String pushed = name(front) + " " + name(next);
							power.setType(Material.AIR);
							pause(5);
							log(pushed + ", " + name(front) + " " + name(next));
						}
					}

					/** Everything in it is made of own blocks. */
					private void makeWorld() {
						Area hut = area(world, 0, 200, 0, 3, 202, 3);
						hut.fill(vault);
						hut.save("e2evaults");
						hut.fill(Material.AIR);
						World rocks = terrain().height((x, z) -> x < 24 ? 80 : 90)
								.ground(likes.get(Material.SAND), likes.get(Material.STONE))
								.top((x, y, z) -> z == 5 ? likes.get(Material.WHITE_WOOL) : null)
								.cliffs(likes.get(Material.BEDROCK))
								.ore(ruby, 4, 5)
								.scatter(1, likes.get(Material.COBWEB))
								.scatter(1, spot -> spot.set(0, 3, 0, oven))
								.scatter(1, "e2evaults")
								.world("e2erocks");
						Map<String, Integer> found = new TreeMap<>();
						for (Block block : area(rocks, 0, -64, 0, 63, 100, 63).blocks()) found.merge(name(block), 1, Integer::sum);
						log(found);
					}

					/** With real mushroom blocks next to them, and some that are gone again. */
					private void build() {
						area(world, 174, -63, 157, 178, -59, 161).blocks().forEach(block -> {
							if ((block.getX() + block.getY() + block.getZ()) % 3 == 0) block.setType(Material.RED_MUSHROOM_BLOCK);
							else ruby.place(block);
						});
						area(world, 175, -62, 158, 177, -60, 160).fill(Material.AIR);
					}

					private void count() {
						int[] found = new int[3];
						area(world, 174, -63, 157, 178, -59, 161).blocks().forEach(block -> found[ruby.is(block) ? 0 : block.getType() == Material.RED_MUSHROOM_BLOCK ? 1 : 2]++);
						log(Arrays.toString(found));
					}
				}
				""");
		server.waitFor("The resource pack for players is ready: 11 blocks, ");
		assertHas(server.run("script info Rocks"), "Blocks: e2ebedrock, e2ecobweb, e2ediamond_ore, e2eoak_planks, e2eoven, e2eruby, ");
		server.run("robot Steve join");
		assertEquals(1, steveShown().stream().filter(shown -> shown.startsWith("pack ")).count());
		server.run("gamemode survival Steve");
		server.run("tp Steve 160.5 -63 160.5 -90 0");
		server.send("script run later(15, () -> log(\"loaded\"))");
		server.waitFor("[run] loaded");
		server.run("minecraft:kill @e[type=!player]");

		assertHas(server.run("script block E2EVAULT Steve"), "Steve has 64 new blocks: e2evault.");
		assertHas(server.run("script block e2evault 130 Steve"), "Steve has 130 new blocks: e2evault.");
		assertEquals("[64, 64, 64, 2]", valueOf("Stream.of(player(\"Steve\").getInventory().getContents()).filter(Objects::nonNull).map(ItemStack::getAmount).toList()"));
		server.run("robot Steve use e2erocks ruby");
		assertEquals(List.of("placed at 162 -63 160"), loggedBy("Rocks", server.run("robot Steve block right 162 -64 160 up")));
		assertEquals(List.of("[AIR, AIR, Ruby ore, AIR, AIR] AIR, 4 5"), rocks("look"));
		// There's Steve.
		assertEquals(List.of(), loggedBy("Rocks", server.run("robot Steve block right 160 -64 160 up")));
		server.run("setblock 161 -63 161 chest");
		assertEquals(List.of(), loggedBy("Rocks", server.run("robot Steve block right 161 -63 161 north")));
		assertTrue(steveSees().startsWith("Chest"), steveSees());
		server.run("robot Steve press escape");
		server.run("robot Steve press sneak");
		assertEquals(List.of("placed at 161 -62 161"), loggedBy("Rocks", server.run("robot Steve block right 161 -63 161 up")));
		server.run("robot Steve press stand");
		assertEquals(List.of("[AIR, AIR, Ruby ore, AIR, AIR] AIR, 3 5"), rocks("look"));
		server.run("robot Steve use e2erocks clear");
		server.run("robot Steve use e2erocks oven");
		server.run("robot Steve block right 162 -64 160 up");
		assertEquals(List.of("true"), rocks("front"));
		server.run("robot Steve block right 163 -64 160 up");
		assertEquals(List.of("[AIR, AIR, E2eoven, E2eoven, AIR] AIR, 3 5"), rocks("look"));
		// By the time the game says that the item was used, there's another block in front of Steve.
		assertEquals(List.of("clicked at 162 -63 160 with HAND"), loggedBy("Rocks", server.run("robot Steve block right 162 -63 160 west")));
		assertEquals(List.of("[AIR, AIR, AIR, E2eoven, AIR] AIR, 3 5"), rocks("look"));
		server.run("robot Steve use e2erocks clear");

		server.send("robot Steve use e2erocks dig");
		String ticks = server.waitFor("[Rocks] ticks ");
		assertEquals(List.of(), server.allLines().stream().filter(line -> line.contains("[Rocks] different: ")).toList());
		int[] took = Stream.of(after("ticks ", ticks).split(" ")).mapToInt(Integer::parseInt).toArray();
		int[] wanted = {13, 23, 1, 58, 6, 13, 0, 21, 6, 6, 3, -1};
		assertEquals(wanted.length, took.length);
		assertTrue(IntStream.range(0, wanted.length).allMatch(i -> Math.abs(wanted[i] - took[i]) <= 2), ticks);
		server.send("robot Steve use e2erocks drops");
		server.waitFor("[Rocks] AIR [] 0 XP");
		assertEquals(List.of("[1 Gem] 5 XP", "[] 0 XP", "[1 Ruby ore] 0 XP", "[[1 Gem] 5 XP, [2 Gem] 5 XP, [3 Gem] 5 XP, [4 Gem] 5 XP]", "[1 E2evault] 0 XP",
				"[1 Gem] 0 XP", "[1 Gem, 1 Torch] 5 XP [Gem, Torch]", "AIR [] 0 XP"), lastOf("Rocks", 8));
		server.send("robot Steve use e2erocks explode");
		for (int i = 0; i < 2; i++) server.waitFor("[Rocks] AIR E2evault AIR [1 Dirt, 1 Gem] 0 XP");
		server.send("robot Steve use e2erocks push");
		server.waitFor("[Rocks] PISTON_HEAD Ruby ore, Ruby ore AIR");
		server.waitFor("[Rocks] E2evault AIR, E2evault AIR");
		server.waitFor("[Rocks] PISTON_HEAD E2eoven, E2eoven AIR");

		server.send("robot Steve use e2erocks world");
		String world = server.waitFor("[Rocks] {");
		Map<String, Integer> found = new HashMap<>();
		for (var count : Pattern.compile("([^ {,][^{=]*)=(\\d+)").matcher(after("[Rocks] ", world)).results().toList()) found.put(count.group(1), Integer.valueOf(count.group(2)));
		assertEquals(Set.of("AIR", "BEDROCK", "E2ebedrock", "E2ecobweb", "E2eoven", "E2esand", "E2estone", "E2evault", "E2ewhite wool", "Ruby ore"), found.keySet());
		assertEquals(64 * 64, found.get("BEDROCK"), world);
		assertTrue(found.get("E2ebedrock") > 200, world);
		assertTrue(found.get("Ruby ore") > 250 && found.get("Ruby ore") < 350, world);
		// Some more is below the buildings that are half over the edge, and others are half inside of it.
		int stone = 24 * 64 * 143 + 39 * 64 * 153 + 64 * 150;
		int rocks = found.get("E2estone") + found.get("Ruby ore");
		assertTrue(rocks > stone - 1000 && rocks < stone + 3000, world);
		assertTrue(found.get("E2evault") > 100, world);
		server.run("script run deleteWorld(\"e2erocks\")");

		server.run("robot Steve use e2erocks pick");
		server.run("robot Steve block middle 162 -62 160 west");
		assertEquals(List.of("true 7"), rocks("hand"));
		server.run("gamemode creative Steve");
		server.run("robot Steve use e2erocks pick");
		server.run("robot Steve block middle 162 -62 160 west");
		assertEquals(List.of("true 1"), rocks("hand"));

		server.run("robot Steve use e2erocks build");
		List<String> built = rocks("count");
		assertEquals(List.of("[65, 33, 27]"), built);
		server.run("robot Steve leave");
		assertEquals(0, server.stop());
		server.start();
		server.run("robot Steve join");
		assertEquals(built, rocks("count"));

		server.run("robot Steve use e2erocks clear");
		server.run("robot Steve leave");
		for (String name : List.of("Rocks", "Robot")) Files.delete(scripts.resolve(name + ".java"));
		assertEquals(0, server.stop());
		// Otherwise all other tests have a resource pack too.
		Files.delete(scripts.resolveSibling("blocks.yml"));
		server.start();
	}

	/** For the server it's a barrier, and what players see is an item in the same place. */
	@Test
	@Order(126)
	void blocksCanBeModels() throws Exception {
		loadRobot();
		Path model = Files.createDirectories(scripts.resolveSibling("pack")).resolve("e2echair.json");
		Files.writeString(model, """
				{"textures": {"0": "minecraft:block/oak_planks"}, "elements": [{"from": [0, 0, 0], "to": [16, 8, 16],
				"faces": {"up": {"uv": [0, 0, 16, 16], "texture": "#0"}}}]}""");
		load("Furniture", """
				public class Furniture extends Script {
					private final World world = world("world");
					private final Block spot = world.getBlockAt(162, -63, 160);
					private final ScriptBlock brick = customBlock("e2ebrick", "minecraft:bricks");
					private final ScriptBlock log = customBlock("e2elog", "minecraft:oak_log");
					private final ScriptBlock stove = customBlock("e2estove", "minecraft:furnace_side").front("minecraft:furnace_front");
					private final ScriptBlock fern = customBlock("e2efern", "e2echair.json").solid(false);
					private ScriptBlock chair;

					@Override
					public void load() {
						chair = customBlock("e2echair", "e2echair.json", "<gold>Chair").xp(3)
								.onClick((player, block) -> sit(player, block))
								.onPlace((player, block) -> log("placed " + chair.is(block)))
								.onBreak((player, block) -> log("broken " + chair.is(block)));
						Area room = area(world, 161, -63, 159, 163, -60, 161);
						playerCommand("e2echair <do>", (player, args) -> {
							switch (args[0]) {
								case "take" -> player.getInventory().setItemInMainHand(chair.item(5));
								case "look" -> log(look());
								case "air" -> spot.setType(Material.AIR);
								case "save" -> room.save("e2eroom");
								case "restore" -> room.restore("e2eroom");
								case "unload" -> steps(() -> {
									// The server keeps it for some seconds when nobody is there any more.
									pauseUntil(() -> !world.isChunkLoaded(10, 10));
									log("unloaded");
								});
								case "seat" -> later(3, () -> log("seat " + (player.getVehicle() instanceof ItemDisplay seat ? place(seat) : null) + " " + place(player)));
								case "stairs" -> sit(player, world.getBlockAt(163, -63, 163));
								case "ground" -> sit(player);
								case "up" -> player.leaveVehicle();
								case "fern" -> player.getInventory().setItemInMainHand(fern.item(5));
								case "plants" -> log(spot.getType() + " " + fern.is(spot) + " " + side(spot) + " " + look().replaceFirst(".*?] ", ""));
								case "huts" -> steps(() -> {
									Area hut = area(world, 0, 200, 0, 4, 200, 0);
									fern.place(world.getBlockAt(4, 200, 0), BlockFace.EAST);
									brick.place(world.getBlockAt(0, 200, 0));
									log.place(world.getBlockAt(1, 200, 0));
									stove.place(world.getBlockAt(2, 200, 0), BlockFace.EAST);
									chair.place(world.getBlockAt(3, 200, 0), BlockFace.EAST);
									hut.save("e2ehut");
									hut.fill(Material.AIR);
									World huts = terrain().height(64).scatter(1, "e2ehut").scatter(1, chair).world("e2ehuts");
									for (int i = 0; i < 100; i++) huts.getChunkAt(i / 10, i % 10).setForceLoaded(true);
									pause(5);
									pauseUntil(() -> huts.getEntitiesByClass(Marker.class).isEmpty());
									log("huts " + count(huts));
								});
							}
						});
					}

					private String place(Entity entity) {
						return entity.getX() + " " + Math.round(entity.getY() * 10) / 10.0 + " " + entity.getZ() + " " + Math.floorMod(Math.round(entity.getYaw()), 360);
					}

					/** Which way the huts and the chairs next to them look. */
					private Map<String, Integer> count(World huts) {
						Map<String, Integer> found = new TreeMap<>();
						for (Block block : area(huts, 0, 60, 0, 159, 70, 159).blocks()) {
							if (block.getY() == 65 && chair.is(block)) found.merge("chair " + side(block), 1, Integer::sum);
							if (!brick.is(block)) continue;
							String what = "broken";
							for (BlockFace side : List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
								Block seat = block.getRelative(side, 3);
								Block plant = block.getRelative(side, 4);
								if (log.is(block.getRelative(side)) && block.getRelative(side, 2).getBlockData().equals(stove.data(side))
										&& chair.is(seat) && side(seat).equals(side.name()) && fern.is(plant) && side(plant).equals(side.name())) what = "hut " + side;
							}
							found.merge(what, 1, Integer::sum);
						}
						found.put("markers", huts.getEntitiesByClass(Marker.class).size());
						return found;
					}

					private String side(Block block) {
						return block.getLocation().toCenterLocation().getNearbyEntitiesByType(ItemDisplay.class, 0.1).stream()
								.map(display -> display.getFacing().name()).collect(Collectors.joining("+"));
					}

					private String look() {
						List<String> seen = world.getEntitiesByClass(ItemDisplay.class).stream().map(display -> display.getX() + " " + display.getY() + " " + display.getZ()
								+ " turned " + Math.round(display.getYaw()) + " " + display.getItemStack().getItemMeta().getItemModel()).toList();
						List<String> lying = world.getEntitiesByClass(Item.class).stream().map(item -> plain(item.getItemStack().effectiveName())).toList();
						int xp = world.getEntitiesByClass(ExperienceOrb.class).stream().mapToInt(orb -> orb.getExperience() * orb.getCount()).sum();
						for (Entity each : world.getEntitiesByClasses(Item.class, ExperienceOrb.class)) each.remove();
						return spot.getType() + " " + chair.is(spot) + " " + seen + " " + lying + " " + xp;
					}
				}
				""");
		server.waitFor("The resource pack for players is ready: 1 file, 5 blocks, ");
		server.run("robot Steve join");
		server.run("gamemode survival Steve");
		server.run("tp Steve 160.5 -63 160.5 -90 0");
		server.send("script run later(15, () -> log(\"loaded\"))");
		server.waitFor("[run] loaded");
		server.run("minecraft:kill @e[type=!player]");

		String there = "BARRIER true [162.5 -62.5 160.5 turned 90 script.java:block/e2echair] [] 0";
		server.run("robot Steve use e2echair take");
		assertEquals(List.of("placed true"), loggedBy("Furniture", server.run("robot Steve block right 162 -64 160 up")));
		assertEquals(List.of(there), chair("look"));
		assertEquals(List.of("broken true"), loggedBy("Furniture", server.run("robot Steve block left 162 -63 160 west")));
		assertEquals(List.of("AIR false [] [Chair] 3"), chair("look"));

		// The space next to it is free, so it's always the chair that Steve clicks on.
		server.run("robot Steve block right 162 -64 160 up");
		server.run("minecraft:kill @e[type=item_display]");
		assertEquals(List.of(there), chair("look"));
		chair("save");
		chair("air");
		assertEquals(List.of("AIR false [] [] 0"), chair("look"));
		chair("restore");
		assertEquals(List.of(there), chair("look"));
		server.run("gamemode creative Steve");
		assertEquals(List.of("broken true"), loggedBy("Furniture", server.run("robot Steve block left 162 -63 160 west")));
		assertEquals(List.of("AIR false [] [] 0"), chair("look"));
		chair("restore");

		// Players walk through this one, but it stays when someone wants to build there.
		chair("air");
		server.run("gamemode survival Steve");
		chair("fern");
		server.run("robot Steve block right 162 -64 160 up");
		assertEquals(List.of("STRUCTURE_VOID true WEST [] 0"), chair("plants"));
		server.run("item replace entity Steve weapon.mainhand with minecraft:stone 5");
		server.run("robot Steve block right 162 -64 160 up");
		assertEquals(List.of("STRUCTURE_VOID true WEST [] 0"), chair("plants"));
		chair("save");
		server.run("setblock 162 -63 159 piston[facing=south]");
		server.run("setblock 162 -62 159 redstone_block");
		server.run("setblock 162 -63 161 water");
		server.send("script run later(15, () -> log(\"flowed\"))");
		server.waitFor("[run] flowed");
		assertEquals(List.of("STRUCTURE_VOID true WEST [] 0"), chair("plants"));
		server.run("fill 150 -63 150 175 -62 175 air replace water");
		for (String place : List.of("162 -62 159", "162 -63 159")) server.run("setblock " + place + " air");
		server.run("robot Steve block left 162 -63 160 west");
		assertEquals(List.of("AIR false  [E2efern] 0"), chair("plants"));
		chair("restore");
		assertEquals(List.of("STRUCTURE_VOID true WEST [] 0"), chair("plants"));
		chair("air");
		server.run("robot Steve use e2echair take");
		server.run("robot Steve block right 162 -64 160 up");

		// Steve sits down on it. For the server, the feet of someone who sits are 0.6 below the seat.
		server.run("item replace entity Steve weapon.mainhand with air");
		server.run("robot Steve block right 162 -63 160 west");
		assertEquals("162.5 -62.5 160.5 90 162.5 -63.1 160.5 90", seat());
		server.run("robot Steve press sneak");
		assertEquals("null 160.5 -63.0 160.5 90", seat());
		server.run("robot Steve press stand");
		server.run("robot Steve block right 162 -63 160 west");
		server.run("tp Steve 170.5 -63 160.5");
		assertEquals("null 170.5 -63.0 160.5 90", seat());
		server.run("tp Steve 160.5 -63 160.5 -90 0");
		server.run("setblock 163 -63 163 oak_stairs[facing=south]");
		chair("stairs");
		assertEquals("163.5 -62.5 163.5 180 163.5 -63.1 163.5 180", seat());
		server.run("setblock 163 -63 163 air");
		assertEquals("null 160.5 -63.0 160.5 180", seat());
		chair("ground");
		assertEquals("160.5 -63.0 160.5 180 160.5 -63.6 160.5 180", seat());
		chair("up");
		assertEquals("null 160.5 -63.0 160.5 180", seat());
		server.run("robot Steve block right 162 -63 160 west");
		server.run("robot Steve leave");
		server.run("robot Steve join");
		server.run("tp Steve 160.5 -63 160.5 -90 0");
		assertEquals("null 160.5 -63.0 160.5 270", seat());
		assertEquals(List.of(there), chair("look"));

		// Without its script, nobody can take it away by accident.
		Path file = scripts.resolve("Furniture.java");
		String code = Files.readString(file);
		Files.delete(file);
		server.run("script reload Furniture");
		server.run("gamemode survival Steve");
		server.run("robot Steve block left 162 -63 160 west");
		load("Furniture", code);
		assertEquals(List.of(there), chair("look"));

		server.run("tp Steve 5000 100 5000");
		server.send("robot Steve use e2echair unload");
		server.waitFor("[Furniture] unloaded");
		server.run("tp Steve 160.5 -63 160.5 -90 0");
		server.send("script run later(15, () -> log(\"back\"))");
		server.waitFor("[run] back");
		assertEquals(List.of(there), chair("look"));

		server.send("robot Steve use e2echair huts");
		String huts = after("[Furniture] ", server.waitFor("[Furniture] huts "));
		Map<String, Integer> found = new HashMap<>();
		for (var count : Pattern.compile("([\\w ]+)=(\\d+)").matcher(huts).results().toList()) found.put(count.group(1).strip(), Integer.valueOf(count.group(2)));
		for (String side : List.of("NORTH", "EAST", "SOUTH", "WEST")) {
			assertTrue(found.getOrDefault("hut " + side, 0) > 8, huts);
			assertTrue(found.getOrDefault("chair " + side, 0) > 8, huts);
		}
		// Some of them are in the same place as others.
		assertTrue(found.getOrDefault("broken", 0) < 10, huts);
		assertTrue(found.keySet().stream().allMatch(what -> what.matches("(hut|chair) [A-Z]+|broken|markers")), huts);
		assertEquals(0, found.get("markers"), huts);

		server.run("robot Steve leave");
		assertEquals(0, server.stop());
		server.start();
		server.run("robot Steve join");
		server.run("tp Steve 160.5 -63 160.5 -90 0");
		server.send("script run later(15, () -> log(\"started\"))");
		server.waitFor("[run] started");
		assertEquals(List.of(there), chair("look"));
		server.send("robot Steve use e2echair huts");
		assertEquals(huts, after("[Furniture] ", server.waitFor("[Furniture] huts ")));
		server.run("script run deleteWorld(\"e2ehuts\")");

		chair("air");
		server.run("robot Steve leave");
		for (Path each : List.of(file, scripts.resolve("Robot.java"), model)) Files.delete(each);
		assertEquals(0, server.stop());
		Files.delete(scripts.resolveSibling("blocks.yml"));
		server.start();
	}

	/** Hoppers, chests and heads that are something special. They still work like always, and nothing that's in them gets lost. */
	@Test
	@Order(126)
	void normalBlocksCanBeSpecial() throws Exception {
		loadRobot();
		String code = """
				public class Special extends Script {
					private static final String GLOBE = "b1dd4fe4a429abd665dfdb3e21321d6efa6a6b5e7b956db9c5d59c9efab25";
					private final World world = world("world");
					private final Block spot = world.getBlockAt(162, -62, 160);
					private final Map<String, ScriptBlock> all = new HashMap<>();
					private List<String> inEvent = List.of();
					private int broken;

					@Override
					public void load() {
						make(item(Material.HOPPER, "<gold>Fast hopper")).every(2, block -> ((Hopper) block.getState(false)).setTransferCooldown(0));
						make(head(GLOBE, "<gold>Globe"));
						make(item(Material.SPAWNER, "<gold>Zombies")).onPlace((player, block) -> {
							CreatureSpawner spawner = (CreatureSpawner) block.getState();
							spawner.setSpawnedType(EntityType.ZOMBIE);
							spawner.update();
							log("placed " + name(block));
						});
						for (Material type : List.of(Material.TORCH, Material.ANVIL, Material.OAK_SLAB, Material.CHEST, Material.CAMPFIRE, Material.SAND, Material.DIRT,
								Material.COPPER_BLOCK, Material.GOLD_BLOCK, Material.STONE_PRESSURE_PLATE, Material.OAK_LEAVES)) {
							make(item(type, "<gold>Special " + type));
						}
						on(BlockBreakEvent.class, event -> broken = Bukkit.getCurrentTick());
						on(BlockDropItemEvent.class, event -> inEvent = event.getItems().stream().map(drop -> plain(drop.getItemStack().effectiveName())).distinct().sorted().toList());
						playerCommand("e2especial <do> [what]", (player, args) -> steps(() -> {
							switch (args[0]) {
								// Paper ignores someone who clicks more than twice in 300 milliseconds, and the robot always uses both hands.
								case "take" -> {
									player.getInventory().setItemInMainHand(all.get(args[1]).item(5));
									pause(7);
									log("take " + args[1]);
								}
								case "look" -> {
									pause(7);
									log("look " + look(0) + " " + (world.getBlockAt(162, -63, 159).getState() instanceof CreatureSpawner spawner ? spawner.getSpawnedType() : "nothing")
											+ " " + player.getInventory().getItemInMainHand().getAmount());
								}
								case "hand" -> log("hand " + plain(player.getInventory().getItemInMainHand().effectiveName()));
								case "place" -> place();
								case "drops" -> drops(player);
								case "away" -> away();
								case "nature" -> nature();
								case "push" -> push();
								case "speed" -> speed();
								case "walk" -> walk(player);
								case "copy" -> copy();
								case "world" -> makeWorld();
								case "wrong" -> wrong();
								case "clear" -> {
									area(world, 155, -63, 155, 195, -50, 170).fill(Material.AIR);
									lying();
								}
							}
						}));
					}

					private ScriptBlock make(ItemStack item) {
						String name = item.getType().getKey().getKey();
						ScriptBlock block = customBlock("e2e" + name, item).onStep((player, there) -> log("stepped on " + name));
						all.put(name, block);
						return block;
					}

					private static String name(Block block) {
						ScriptBlock own = customBlock(block);
						return block.getType() + (own == null ? "" : " " + plain(own.item().effectiveName()));
					}

					private List<String> look(int more) {
						return area(world, 162 + more, -63, 157, 162 + more, -59, 163).blocks().stream().filter(block -> !block.isEmpty()).map(block -> name(block)).sorted().toList();
					}

					private void place() {
						for (String what : List.of("hopper NORTH", "hopper EAST", "chest NORTH", "chest EAST", "oak_leaves NORTH", "player_head NORTH", "player_head EAST")) {
							String[] words = what.split(" ");
							all.get(words[0]).place(spot, BlockFace.valueOf(words[1]));
							String more = switch (spot.getState()) {
								case Skull head -> plain(head.customName()) + " " + head.getPlayerProfile().getTextures().getSkin().getPath().endsWith(GLOBE);
								case Container box -> plain(box.customName());
								default -> "-";
							};
							log("place " + spot.getBlockData().getAsString().replace("minecraft:", "") + " " + more);
						}
						spot.setType(Material.AIR);
					}

					/** Lets Steve break the block, and waits for it. */
					private void dig(String tool) {
						player("Steve").getInventory().setItemInMainHand(tool.equals("hand") ? null : item(tool));
						broken = 0;
						int start = Bukkit.getCurrentTick() + 1;
						later(1, () -> console("robot Steve block left 162 -62 160 west"));
						pauseUntil(() -> broken > 0 || Bukkit.getCurrentTick() > start + 100);
						pause(1);
					}

					/** How many of everything lie around. They're gone then. */
					private Map<String, Integer> lying() {
						Map<String, Integer> found = new TreeMap<>();
						for (Item item : world.getEntitiesByClass(Item.class)) {
							found.merge(plain(item.getItemStack().effectiveName()), item.getItemStack().getAmount(), Integer::sum);
							item.remove();
						}
						return found;
					}

					/** @param what a normal one when it's in capital letters */
					private void fill(String what) {
						if (all.containsKey(what)) all.get(what).place(spot);
						else spot.setType(Material.valueOf(what));
						switch (spot.getState()) {
							case Container box -> {
								List<ItemStack> things = List.of(ItemStack.of(Material.DIRT, 64), ItemStack.of(Material.DIRT, 64), all.get("hopper").item(3), ItemStack.of(Material.CHEST),
										all.get("chest").item());
								for (int i = 0; i < things.size(); i++) box.getInventory().setItem(i, things.get(i));
							}
							case Campfire fire -> {
								fire.setItem(0, ItemStack.of(Material.BEEF));
								fire.setCookTimeTotal(0, 600);
								fire.update();
							}
							default -> throw new IllegalStateException(what);
						}
					}

					private void drops(Player player) {
						player.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, 10_000, 40));
						for (String what : List.of("chest hand", "CHEST hand", "hopper wooden_pickaxe", "hopper hand", "campfire hand")) {
							fill(what.split(" ")[0]);
							dig(what.split(" ")[1]);
							log("drops " + what + " " + lying() + " " + name(spot));
							if (what.equals("chest hand")) log("drops in the event " + inEvent);
						}
						// It only gets its things when someone opens it.
						for (String what : List.of("CHEST", "chest")) {
							if (what.equals("chest")) all.get("chest").place(spot);
							else spot.setType(Material.CHEST);
							Chest chest = (Chest) spot.getState();
							chest.setLootTable(org.bukkit.loot.LootTables.SIMPLE_DUNGEON.getLootTable(), 5);
							chest.update();
							dig("hand");
							Map<String, Integer> found = lying();
							log("loot " + found.remove(what.equals("chest") ? "Special CHEST" : "Chest") + " " + (found.size() > 2) + " " + found);
						}
						player.setGameMode(GameMode.CREATIVE);
						fill("chest");
						dig("hand");
						log("drops creative " + lying());
						fill("chest");
						world.createExplosion(spot.getLocation().add(0.5, 2, 0.5), 4);
						pause(2);
						log("drops explosion " + lying());
						fill("chest");
						console("setblock 162 -62 160 air destroy");
						log("drops command " + lying());
						player.setGameMode(GameMode.SURVIVAL);
						player.clearActivePotionEffects();
					}

					/** Water, and what they hang on. */
					private void away() {
						all.get("player_head").place(world.getBlockAt(162, -63, 162));
						world.getBlockAt(162, -63, 164).setType(Material.WATER);
						pause(30);
						log("away " + lying() + " " + world.getBlockAt(162, -63, 162).getType());
						area(world, 155, -63, 155, 170, -63, 172).fill(Material.AIR);
						spot.getRelative(BlockFace.DOWN).setType(Material.STONE);
						all.get("torch").place(spot);
						spot.getRelative(BlockFace.DOWN).setType(Material.AIR);
						pause(2);
						log("away " + lying() + " " + spot.getType());
					}

					/** Copper gets old, grass grows over dirt, and sand falls down. */
					private void nature() {
						world.setTime(6000);
						Block grass = world.getBlockAt(170, -63, 164);
						grass.setType(Material.GRASS_BLOCK);
						Block earth = grass.getRelative(BlockFace.WEST);
						earth.setType(Material.DIRT);
						Block special = grass.getRelative(BlockFace.EAST);
						all.get("dirt").place(special);
						// They only get old when there aren't many others.
						List<Block> old = List.of(world.getBlockAt(170, -63, 156), world.getBlockAt(182, -63, 156));
						List<Block> copper = List.of(world.getBlockAt(176, -63, 156), world.getBlockAt(188, -63, 156));
						old.forEach(block -> block.setType(Material.COPPER_BLOCK));
						copper.forEach(block -> all.get("copper_block").place(block));
						int before = world.getGameRuleValue(GameRules.RANDOM_TICK_SPEED);
						world.setGameRule(GameRules.RANDOM_TICK_SPEED, 4000);
						pause(120);
						world.setGameRule(GameRules.RANDOM_TICK_SPEED, before);
						log("nature " + name(earth) + ", " + name(special) + ", " + old.stream().anyMatch(block -> block.getType() != Material.COPPER_BLOCK) + ", "
								+ copper.stream().map(block -> name(block)).distinct().toList());
						Block high = world.getBlockAt(180, -60, 162);
						Block next = world.getBlockAt(184, -60, 162);
						all.get("sand").place(high);
						next.setType(Material.SAND);
						pause(30);
						log("nature " + name(high) + ", " + name(next));
					}

					private void push() {
						Block piston = world.getBlockAt(170, -62, 160);
						Block power = piston.getRelative(BlockFace.WEST);
						Block front = piston.getRelative(BlockFace.EAST);
						for (boolean isSpecial : List.of(false, true)) {
							piston.setBlockData(Bukkit.createBlockData("piston[facing=east]"));
							if (isSpecial) all.get("gold_block").place(front);
							else front.setType(Material.GOLD_BLOCK);
							power.setType(Material.REDSTONE_BLOCK);
							pause(5);
							log("push " + name(front) + ", " + name(front.getRelative(BlockFace.EAST)));
							area(world, 169, -62, 160, 172, -62, 160).fill(Material.AIR);
						}
					}

					/** Each hopper between two chests. */
					private void speed() {
						List<Block> hoppers = List.of(world.getBlockAt(184, -62, 160), world.getBlockAt(187, -62, 160));
						for (Block hopper : hoppers) {
							hopper.getRelative(BlockFace.UP).setType(Material.CHEST);
							hopper.getRelative(BlockFace.DOWN).setType(Material.CHEST);
						}
						hoppers.getFirst().setType(Material.HOPPER);
						all.get("hopper").place(hoppers.getLast());
						for (Block hopper : hoppers) {
							for (int i = 0; i < 5; i++) ((Chest) hopper.getRelative(BlockFace.UP).getState()).getInventory().addItem(ItemStack.of(Material.DIRT, 64));
						}
						pause(80);
						List<Integer> moved = hoppers.stream().map(hopper -> Stream.of(((Chest) hopper.getRelative(BlockFace.DOWN).getState()).getInventory().getContents())
								.filter(Objects::nonNull).mapToInt(ItemStack::getAmount).sum()).toList();
						log("speed " + (moved.getFirst() > 5 && moved.getFirst() < 12) + " " + (moved.getLast() > 30) + " " + moved);
					}

					/** Some of them aren't as high as a whole block. */
					private void walk(Player player) {
						Location far = spot.getLocation().add(0.5, 5.3, 0.5);
						for (String what : List.of("gold_block 1", "oak_slab 0.5", "hopper 1", "hopper 0.6875", "chest 0.875", "chest 0.5", "stone_pressure_plate 0")) {
							String[] words = what.split(" ");
							all.get(words[0]).place(spot);
							Location to = spot.getLocation().add(0.5, Double.parseDouble(words[1]), 0.5);
							new PlayerMoveEvent(player, far, to).callEvent();
							new PlayerMoveEvent(player, to, far).callEvent();
						}
						spot.setType(Material.AIR);
						log("walked");
					}

					/** With what's inside. */
					private void copy() {
						((Hopper) world.getBlockAt(162, -63, 160).getState()).getInventory().addItem(ItemStack.of(Material.DIAMOND, 7));
						area(world, 161, -63, 157, 163, -59, 163).save("e2especial");
						paste("e2especial", new Location(world, 181, -63, 157));
						log("copy " + look(20) + " " + Stream.of(((Hopper) world.getBlockAt(182, -63, 160).getState()).getInventory().getContents()).filter(Objects::nonNull).toList());
					}

					private void makeWorld() {
						World made = terrain().ground(Material.STONE).scatter(1, place -> place.set(0, 0, 0, all.get("chest"), BlockFace.EAST))
								.scatter(1, place -> place.set(0, 0, 0, all.get("player_head"), BlockFace.WEST)).world("e2especial");
						for (int i = 0; i < 16; i++) made.getChunkAt(i / 4, i % 4).setForceLoaded(true);
						pause(5);
						pauseUntil(() -> made.getEntitiesByClass(Marker.class).isEmpty());
						Map<String, Integer> found = new TreeMap<>();
						for (Block block : area(made, 0, 60, 0, 63, 70, 63).blocks()) {
							if (block.getState() instanceof Chest chest) found.merge(name(block) + " " + block.getBlockData().getAsString().contains("facing=east") + " " + plain(chest.customName()), 1, Integer::sum);
							if (block.getState() instanceof Skull head) {
								found.merge(name(block) + " " + block.getBlockData().getAsString().contains("rotation=12") + " " + plain(head.customName()) + " "
										+ head.getPlayerProfile().getTextures().getSkin().getPath().endsWith(GLOBE), 1, Integer::sum);
							}
						}
						log("world " + found);
					}

					private void wrong() {
						for (Material type : List.of(Material.RED_BED, Material.OAK_DOOR, Material.SUNFLOWER, Material.WHITE_SHULKER_BOX, Material.BEEHIVE, Material.STICK)) {
							try {
								customBlock("e2ewrong", ItemStack.of(type));
								log("wrong nothing " + type);
							} catch (IllegalArgumentException e) {
								log("wrong " + e.getMessage().replace("Material.", "").replaceFirst("[,.].*", ""));
							}
						}
					}
				}
				""";
		load("Special", code);
		server.run("robot Steve join");
		server.run("gamemode survival Steve");
		server.run("tp Steve 160.5 -63 160.5 -90 0");
		server.send("script run later(15, () -> log(\"loaded\"))");
		server.waitFor("[run] loaded");
		server.run("minecraft:kill @e[type=!player]");
		assertEquals(List.of("hopper[enabled=true,facing=down] Fast hopper", "hopper[enabled=true,facing=east] Fast hopper",
				"chest[facing=north,type=single,waterlogged=false] Special CHEST", "chest[facing=east,type=single,waterlogged=false] Special CHEST",
				"oak_leaves[distance=7,persistent=true,waterlogged=false] -", "player_head[powered=false,rotation=0] Globe true", "player_head[powered=false,rotation=4] Globe true"),
				special("place", 7));
		assertEquals(List.of("RED_BED can't be something special", "OAK_DOOR can't be something special", "SUNFLOWER can't be something special",
				"WHITE_SHULKER_BOX can't be something special", "BEEHIVE can't be something special", "STICK isn't a block"),
				special("wrong", 6));

		// The server places these itself. The torch is on a wall, and the anvil hangs in the air.
		server.run("setblock 163 -61 160 stone");
		server.run("setblock 163 -60 159 stone");
		for (String each : List.of("hopper 162 -64 160 up", "torch 163 -61 160 west", "anvil 163 -60 159 west", "player_head 162 -64 161 up", "oak_slab 162 -64 158 up",
				"spawner 162 -64 159 up")) {
			String[] words = each.split(" ", 2);
			special("take " + words[0], 1);
			server.run("robot Steve block right " + words[1]);
		}
		assertEquals("placed SPAWNER Zombies", lastOf("Special", 1).getFirst());
		special("take oak_slab", 1);
		// Another one would make two slabs of it.
		server.run("robot Steve block right 162 -63 158 up");
		String placed = "[ANVIL Special ANVIL, HOPPER Fast hopper, OAK_SLAB Special OAK_SLAB, PLAYER_HEAD Globe, SPAWNER Zombies, WALL_TORCH Special TORCH] ZOMBIE ";
		assertEquals(List.of(placed + 5), special("look", 1));
		server.run("item replace entity Steve weapon.mainhand with minecraft:oak_slab 5");
		server.run("robot Steve block right 162 -63 158 up");
		assertEquals(List.of(placed + 5), special("look", 1));
		server.run("item replace entity Steve weapon.mainhand with minecraft:hopper 5");
		server.run("robot Steve block right 162 -64 162 up");
		placed = placed.replace("ANVIL, HOPPER", "ANVIL, HOPPER, HOPPER");
		assertEquals(List.of(placed + 4), special("look", 1));
		server.run("item replace entity Steve weapon.mainhand with air");
		server.run("robot Steve block right 162 -63 160 west");
		assertTrue(steveSees().startsWith("Fast hopper"), steveSees());
		server.run("robot Steve press escape");
		server.run("gamemode creative Steve");
		server.run("robot Steve block middle 162 -63 160 west");
		assertEquals(List.of("Fast hopper"), special("hand", 1));
		server.run("gamemode survival Steve");
		assertEquals(List.of(placed.substring(0, placed.indexOf(']') + 1) + " [ItemStack{DIAMOND x 7}]"), special("copy", 1));

		// They remember it when the server restarts. Without their script, nobody breaks them, and nobody makes normal ones of the items.
		Path file = scripts.resolve("Special.java");
		special("take chest", 1);
		Files.delete(file);
		server.run("script reload Special");
		server.run("robot Steve block right 162 -64 163 up");
		server.run("robot Steve leave");
		assertEquals(0, server.stop());
		server.start();
		server.run("robot Steve join");
		server.run("gamemode survival Steve");
		server.run("tp Steve 160.5 -63 160.5 -90 0");
		server.run("item replace entity Steve weapon.mainhand with minecraft:netherite_pickaxe");
		server.run("effect give Steve minecraft:haste 100 40");
		// The second one is a normal hopper.
		for (String place : List.of("162 -63 160 west", "162 -63 162 west")) {
			server.send("script run later(15, () -> log(\"ready\"))");
			server.waitFor("[run] ready");
			server.run("robot Steve block left " + place);
		}
		server.send("script run later(15, () -> log(\"tried\"))");
		server.waitFor("[run] tried");
		load("Special", code);
		assertEquals(List.of(placed.replace("ANVIL, HOPPER, HOPPER", "ANVIL, HOPPER") + 1), special("look", 1));
		special("clear", 0);

		List<String> drops = special("drops", 11);
		String inside = "{Chest=1, Dirt=128, Fast hopper=3, Special CHEST=";
		assertEquals(List.of("chest hand " + inside + "2} AIR", "in the event [Chest, Dirt, Fast hopper, Special CHEST]", "CHEST hand " + inside.replace("Chest=1", "Chest=2") + "1} AIR",
				"hopper wooden_pickaxe " + inside.replace("hopper=3", "hopper=4") + "1} AIR", "hopper hand " + inside + "1} AIR", "campfire hand {Raw Beef=1, Special CAMPFIRE=1} AIR"),
				drops.subList(0, 6));
		// The same things as out of a normal one.
		assertTrue(drops.get(6).startsWith("1 true {"), drops.get(6));
		assertEquals(drops.get(6), drops.get(7));
		assertEquals(List.of("creative " + inside + "1}", "explosion " + inside + "2}", "command " + inside + "2}"), drops.subList(8, 11));

		assertEquals(List.of("{Globe=1} WATER", "{Special TORCH=1} AIR"), special("away", 2));
		assertEquals(List.of("GRASS_BLOCK, DIRT Special DIRT, true, [COPPER_BLOCK Special COPPER_BLOCK]", "SAND Special SAND, AIR"), special("nature", 2));
		assertEquals(List.of("PISTON_HEAD, GOLD_BLOCK", "GOLD_BLOCK Special GOLD_BLOCK, AIR"), special("push", 2));
		String speed = special("speed", 1).getFirst();
		assertTrue(speed.startsWith("true true "), speed);
		assertEquals(List.of("on gold_block", "on oak_slab", "on hopper", "on hopper", "on chest", "on stone_pressure_plate", "walked"), special("walk", 7));
		String world = special("world", 1).getFirst();
		assertTrue(world.matches("\\{CHEST Special CHEST true Special CHEST=\\d+, PLAYER_HEAD Globe true Globe true=\\d+}"), world);
		server.run("script run deleteWorld(\"e2especial\")");

		// The one from the docs only takes things without a name.
		Path settings = Files.createDirectories(scripts.resolveSibling("settings")).resolve("SellChest.yml");
		Files.writeString(settings, "seconds: 1.0\n");
		load("SellChest", Examples.all().get("SellChest"));
		server.run("script run money(player(\"Steve\")).set(0)");
		server.run("clear Steve");
		server.run("script block sell_chest 1 Steve");
		server.run("robot Steve block right 162 -64 160 up");
		server.run("item replace block 162 -63 160 container.0 with minecraft:iron_ingot[custom_name=Ruby] 5");
		server.run("item replace block 162 -63 160 container.1 with minecraft:dirt 3");
		server.run("item replace block 162 -63 160 container.2 with minecraft:iron_ingot 12");
		waitUntil(() -> valueOf("money(player(\"Steve\"))").equals("$120"));
		String left = String.join(" ", server.run("data get block 162 -63 160 Items"));
		assertTrue(left.contains("Slot: 0b") && left.contains("Slot: 1b") && !left.contains("Slot: 2b"), left);

		// They need no room among the mushroom blocks, and players no resource pack.
		assertTrue(Files.notExists(scripts.resolveSibling("blocks.yml")));
		special("clear", 0);
		server.run("robot Steve leave");
		for (String name : List.of("SellChest", "Special", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
		Files.delete(settings);
	}

	/** Lets the script do something, and gives back what it writes then without the first word. */
	private static List<String> special(String what, int lines) throws InterruptedException {
		int before = loggedBy("Special", server.allLines()).size();
		server.run("robot Steve use e2especial " + what);
		waitUntil(() -> loggedBy("Special", server.allLines()).size() >= before + lines);
		return loggedBy("Special", server.allLines()).stream().skip(before).limit(lines).map(line -> line.substring(line.indexOf(' ') + 1)).toList();
	}

	/** Machines and lamps, and blocks that get another look while they're in the world. */
	@Test
	@Order(126)
	void blocksDoThingsByThemselves() throws Exception {
		loadRobot();
		Path model = Files.createDirectories(scripts.resolveSibling("pack")).resolve("e2ebox.json");
		Files.writeString(model, """
				{"textures": {"0": "minecraft:block/oak_planks"}, "elements": [{"from": [0, 0, 0], "to": [16, 8, 16],
				"faces": {"up": {"uv": [0, 0, 16, 16], "texture": "#0"}}}]}""");
		String code = """
				public class Machines extends Script {
					private final World world = world("world");
					private final Block spot = world.getBlockAt(162, -58, 160);
					private final Block lit = world.getBlockAt(162, -50, 160);
					private ScriptBlock maker;
					private ScriptBlock lamp;
					private int start;
					private boolean isLogging;

					@Override
					public void load() {
						maker = customBlock("e2emaker", "minecraft:blast_furnace_side").front("minecraft:blast_furnace_front").every(10, block -> {
							if (isLogging) log("made at " + block.getX() + " after " + (Bukkit.getCurrentTick() - start) + " " + maker.is(block));
						});
						lamp = customBlock("e2elamp", "minecraft:glowstone").light(15).turned();
						playerCommand("e2emachines <do>", (player, args) -> {
							switch (args[0]) {
								case "maker" -> {
									isLogging = true;
									start = Bukkit.getCurrentTick();
									maker.place(spot, BlockFace.EAST);
								}
								case "loud" -> isLogging = true;
								case "quiet" -> isLogging = false;
								case "data" -> log(maker.data().getAsString());
								case "look" -> log(spot.getType() + " " + maker.is(spot) + " " + spot.getBlockData().equals(maker.data(BlockFace.EAST)) + " " + facing());
								case "lamp" -> steps(() -> {
									lamp.place(lit);
									world.getBlockAt(162, -50, 190).setType(Material.GLOWSTONE);
									pause(5);
									log("light " + light(lit).equals(light(world.getBlockAt(162, -50, 190))) + " " + light(lit));
								});
								case "take" -> player.getInventory().setItemInMainHand(lamp.item(5));
								case "dark" -> log("light " + light(lit) + " " + lights());
								case "count" -> log("lights " + lights());
								case "paste" -> steps(() -> {
									area(world, 160, -52, 158, 164, -48, 162).save("e2elamp");
									paste("e2elamp", new Location(world, 170, -52, 158));
									pause(130);
									log("pasted " + lamp.is(world.getBlockAt(172, -50, 160)) + " " + lights());
									world.getBlockAt(172, -50, 160).setType(Material.AIR);
									pause(30);
									log("gone " + lights());
								});
								case "things" -> log(world.getNearbyEntitiesByType(Item.class, lit.getLocation(), 3).stream().map(item -> item.getItemStack().getType()).distinct().sorted().toList());
								case "clear" -> area(world, 155, -63, 155, 180, -40, 195).fill(Material.AIR);
							}
						});
					}

					private String facing() {
						return world.getNearbyEntitiesByType(ItemDisplay.class, spot.getLocation().toCenterLocation(), 0.1).stream().map(display -> display.getFacing().name()).toList().toString();
					}

					/** How bright it is around a lamp. */
					private List<Integer> light(Block lamp) {
						return Stream.of(lamp.getRelative(0, 1, 0), lamp.getRelative(1, 0, 0), lamp.getRelative(0, -1, 0), lamp.getRelative(0, 4, 0), lamp.getRelative(2, 1, 3),
								lamp.getRelative(-3, -2, 0)).map(block -> (int) block.getLightFromBlocks()).toList();
					}

					private long lights() {
						return area(world, 155, -60, 155, 180, -40, 175).blocks().stream().filter(block -> block.getType() == Material.LIGHT).count();
					}
				}
				""";
		load("Machines", code);
		server.waitFor("The resource pack for players is ready: ");
		server.run("robot Steve join");
		server.run("gamemode survival Steve");
		server.run("tp Steve 160.5 -50 160.5 -90 0");
		server.send("script run later(15, () -> log(\"loaded\"))");
		server.waitFor("[run] loaded");

		machines("maker");
		for (String made : List.of("10", "20", "30")) server.waitFor("[Machines] made at 162 after " + made + " true");
		// This one comes without any event.
		String data = after("[Machines] ", machines("data").getFirst());
		server.run("setblock 165 -58 160 " + data);
		server.waitFor("[Machines] made at 165 after ");

		// It sleeps while nobody is there.
		server.run("tp Steve 5000 100 5000");
		waitUntil(() -> valueOf("world(\"world\").isChunkLoaded(10, 10)").equals("false"));
		int before = made();
		server.run("robot Steve wait");
		server.run("robot Steve wait");
		assertEquals(before, made());
		server.run("tp Steve 160.5 -50 160.5 -90 0");
		waitUntil(() -> made() > before + 3);

		// With a 3D model it's another block for the server, and later it's a picture again.
		assertEquals(List.of("BROWN_MUSHROOM_BLOCK true true []"), machines("look").stream().map(look -> look.replaceFirst("RED_|MUSHROOM_STEM", "BROWN_")).toList());
		String other = code.replace("\"minecraft:blast_furnace_side\").front(\"minecraft:blast_furnace_front\")", "\"e2ebox.json\")").replace("spot.getBlockData().equals(maker.data(BlockFace.EAST))", "true");
		load("Machines", other);
		// It looks through all loaded parts of the worlds, a few in each tick.
		waitUntil(() -> machines("look").equals(List.of("BARRIER true true [EAST]")));
		machines("loud");
		server.waitFor("[Machines] made at 162 after ");
		load("Machines", code);
		waitUntil(() -> machines("look").getFirst().endsWith(" true true []"));

		// The light is the same as with a real lamp.
		server.send("robot Steve use e2emachines lamp");
		server.waitFor("[Machines] light true [14, 14, 14, 11, 9, 10]");
		assertEquals(List.of("lights 6"), machines("count"));
		server.send("robot Steve use e2emachines paste");
		server.waitFor("[Machines] pasted true 12");
		server.waitFor("[Machines] gone 6");
		server.run("gamemode creative Steve");
		server.run("robot Steve block left 162 -50 160 west");
		server.run("robot Steve wait");
		assertEquals(List.of("light [0, 0, 0, 0, 0, 0] 0"), machines("dark"));
		machines("take");
		server.run("setblock 162 -51 160 stone");
		server.run("robot Steve block right 162 -51 160 up");
		assertEquals(List.of("lights 5"), machines("count"));

		server.run("robot Steve leave");
		assertEquals(0, server.stop());
		server.start();
		server.run("robot Steve join");
		server.run("tp Steve 160.5 -50 160.5 -90 0");
		server.send("script run later(15, () -> log(\"started\"))");
		server.waitFor("[run] started");
		assertEquals(List.of("lights 5"), machines("count"));
		machines("loud");
		server.waitFor("[Machines] made at 162 after ");
		server.run("setblock 162 -50 160 air");
		waitUntil(() -> machines("count").equals(List.of("lights 0")));

		// The one from the docs makes something better for a price.
		load("Generators", Examples.all().get("Generators"));
		server.run("gamemode survival Steve");
		server.run("clear Steve");
		server.run("script block generator_1 1 Steve");
		server.run("robot Steve block right 162 -51 160 up");
		waitUntil(() -> machines("things").equals(List.of("[COAL]")));
		assertEquals(List.of("lights 5"), machines("count"));
		heard("Steve");
		server.run("robot Steve block right 162 -50 160 up");
		assertEquals(List.of("The next level costs 32 Coal."), heard("Steve"));
		server.run("give Steve coal 40");
		server.run("robot Steve block right 162 -50 160 up");
		assertEquals("Now it makes Iron Ingot!", heard("Steve").getLast());
		waitUntil(() -> machines("things").equals(List.of("[COAL, IRON_INGOT]")));
		assertEquals(List.of("lights 5"), machines("count"));
		assertHas(server.run("clear Steve"), "Removed 8 item(s) from player Steve");
		server.run("minecraft:kill @e[type=item]");
		Files.delete(scripts.resolve("Generators.java"));
		server.run("script reload Generators");
		Files.delete(scripts.resolveSibling("settings").resolve("Generators.yml"));

		machines("clear");
		server.run("robot Steve leave");
		for (Path each : List.of(scripts.resolve("Machines.java"), scripts.resolve("Robot.java"), model)) Files.delete(each);
		assertEquals(0, server.stop());
		Files.delete(scripts.resolveSibling("blocks.yml"));
		server.start();
	}

	private static List<String> machines(String what) {
		return loggedBy("Machines", server.run("robot Steve use e2emachines " + what)).stream().filter(line -> !line.startsWith("made ")).toList();
	}

	/** How often the machines made something. */
	private static int made() {
		return (int) server.allLines().stream().filter(line -> line.contains("[Machines] made at ")).count();
	}

	/** Where Steve sits, and where Steve is. */
	private static String seat() {
		server.send("robot Steve use e2echair seat");
		return after("[Furniture] seat ", server.waitFor("[Furniture] seat "));
	}

	private static List<String> chair(String what) {
		return loggedBy("Furniture", server.run("robot Steve use e2echair " + what));
	}

	private static List<String> rocks(String what) {
		return loggedBy("Rocks", server.run("robot Steve use e2erocks " + what));
	}

	private static List<String> lastOf(String script, int count) {
		List<String> all = loggedBy(script, server.allLines());
		return all.subList(all.size() - count, all.size());
	}

	/** Explosions, sand, beds, giant mushrooms, lava, pistons and worlds that close. */
	@Test
	@Order(126)
	void nothingTakesOwnBlocksAway() throws Exception {
		loadRobot();
		Path model = Files.createDirectories(scripts.resolveSibling("pack")).resolve("e2efern.json");
		Files.writeString(model, """
				{"textures": {"0": "minecraft:block/oak_planks"}, "elements": [{"from": [0, 0, 0], "to": [16, 8, 16],
				"faces": {"up": {"uv": [0, 0, 16, 16], "texture": "#0"}}}]}""");
		load("Trouble", """
				public class Trouble extends Script {
					private final World world = world("world");
					private final Block spot = world.getBlockAt(163, -62, 170);
					private ScriptBlock rock;
					private ScriptBlock fern;

					@Override
					public void load() {
						rock = customBlock("e2erock", "minecraft:stone").like(Material.STONE);
						fern = customBlock("e2efern", "e2efern.json").solid(false);
						playerCommand("e2etrouble <do> [with]", (player, args) -> steps(() -> {
							switch (args[0]) {
								case "explosions" -> explosions();
								case "sand" -> sand();
								case "bed" -> {
									spot.getRelative(0, -1, 0).setType(Material.STONE);
									spot.getRelative(-1, -1, 0).setType(Material.STONE);
									if (args.length > 1) fern.place(spot);
									player.getInventory().setItemInMainHand(ItemStack.of(Material.RED_BED));
								}
								case "slept" -> log("bed " + Tag.BEDS.isTagged(spot.getRelative(-1, 0, 0).getType()) + " " + Tag.BEDS.isTagged(spot.getType()) + " " + fern.is(spot));
								case "mushroom" -> mushroom();
								case "lava" -> lava();
								case "world" -> closingWorld();
								case "clear" -> {
									area(world, 155, -63, 155, 185, -40, 185).fill(Material.AIR);
									lying();
								}
							}
						}));
					}

					/** What's on the ground, and then it's gone. */
					private String lying() {
						List<Item> all = List.copyOf(world.getEntitiesByClass(Item.class));
						String text = all.stream().map(Item::getItemStack).map(item -> item.getAmount() + " " + (fern.is(item) ? "fern" : rock.is(item) ? "rock" : item.getType())).sorted().toList().toString();
						all.forEach(Item::remove);
						return text;
					}

					/** Digs a hole into a big ground, 5 times. */
					private int broken(Consumer<Area> fill, Class<? extends Entity> type) {
						Area ground = area(world, 160, -63, 160, 168, -58, 168);
						int broken = 0;
						for (int i = 0; i < 5; i++) {
							fill.accept(ground);
							pause(2);
							if (type == null) world.createExplosion(new Location(world, 164.5, -56.5, 164.5), 4, false, true);
							else {
								Entity entity = world.spawn(new Location(world, 164.5, -57, 164.5), type);
								if (entity instanceof TNTPrimed tnt) tnt.setFuseTicks(1);
								if (entity instanceof Creeper creeper) creeper.explode();
								pauseUntil(() -> !entity.isValid());
							}
							pause(1);
							broken += (int) ground.blocks().stream().filter(Block::isEmpty).count();
							lying();
						}
						ground.fill(Material.AIR);
						return broken;
					}

					private void explosions() {
						List<String> all = new ArrayList<>();
						for (Class<? extends Entity> type : Arrays.asList(TNTPrimed.class, Creeper.class, null)) {
							all.add(broken(ground -> ground.fill(Material.STONE), type) + " " + broken(ground -> ground.fill(rock), type));
						}
						log("explosions " + String.join(" ", all));
					}

					private void sand() {
						spot.getRelative(0, -1, 0).setType(Material.STONE);
						fern.place(spot);
						world.spawn(spot.getLocation().add(0.5, 3, 0.5), FallingBlock.class, sand -> sand.setBlockData(Material.SAND.createBlockData()));
						pauseUntil(() -> !fern.is(spot));
						pause(3);
						log("sand " + spot.getType() + " " + lying());
						spot.setType(Material.AIR);
					}

					/** One grows next to a wall of own blocks. */
					private void mushroom() {
						Block small = world.getBlockAt(170, -62, 170);
						Area wall = area(world, 172, -62, 166, 172, -48, 174);
						wall.fill(rock);
						small.getRelative(BlockFace.DOWN).setType(Material.MYCELIUM);
						small.setType(Material.RED_MUSHROOM);
						for (int i = 0; i < 300 && small.getType() == Material.RED_MUSHROOM; i++) small.applyBoneMeal(BlockFace.UP);
						int big = (int) area(world, 166, -62, 166, 171, -48, 174).blocks().stream().filter(block -> block.getType() == Material.RED_MUSHROOM_BLOCK).count();
						log("mushroom " + small.getType() + " " + (big > 20) + ", rocks " + wall.blocks().stream().allMatch(rock::is));
						area(world, 166, -63, 166, 172, -40, 174).fill(Material.AIR);
					}

					/** Whether lava lights a fire next to these blocks. */
					private boolean burns(Consumer<Block> side) {
						Block lava = world.getBlockAt(178, -62, 170);
						Area around = area(world, 175, -61, 167, 181, -59, 173);
						lava.getRelative(BlockFace.DOWN).setType(Material.STONE);
						for (BlockFace face : List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) side.accept(lava.getRelative(face));
						lava.setType(Material.LAVA);
						int before = world.getGameRuleValue(GameRules.RANDOM_TICK_SPEED);
						world.setGameRule(GameRules.RANDOM_TICK_SPEED, 4000);
						boolean burns = false;
						for (int i = 0; i < 60 && !burns; i++) {
							pause(1);
							burns = around.blocks().stream().anyMatch(block -> block.getType() == Material.FIRE);
						}
						world.setGameRule(GameRules.RANDOM_TICK_SPEED, before);
						area(world, 175, -63, 167, 181, -57, 173).fill(Material.AIR);
						return burns;
					}

					private void lava() {
						log("planks " + burns(block -> block.setType(Material.OAK_PLANKS)) + " rock " + burns(rock::place));
					}

					private void closingWorld() {
						World closing = terrain().ground(Material.STONE).world("e2eclosing");
						Block there = closing.getHighestBlockAt(0, 0).getRelative(BlockFace.UP);
						there.getChunk().setForceLoaded(true);
						fern.place(there);
						pauseUntil(() -> !closing.getEntitiesByClass(ItemDisplay.class).isEmpty());
						ItemDisplay shown = closing.getEntitiesByClass(ItemDisplay.class).iterator().next();
						boolean wasThere = shown.isValid();
						Bukkit.unloadWorld(closing, false);
						log("world " + wasThere + " " + shown.isValid() + " " + (Bukkit.getWorld("e2eclosing") == null));
					}
				}
				""");
		server.run("robot Steve join");
		server.run("gamemode creative Steve");
		server.run("tp Steve 160.5 -62 170.5 -90 0");
		server.run("robot Steve wait");

		// By a TNT, a creeper and a plugin: as much as of real stone.
		String broken = trouble("explosions", "explosions ");
		List<Integer> counts = Stream.of(broken.split(" ")).skip(1).map(Integer::valueOf).toList();
		for (int i = 0; i < counts.size(); i += 2) {
			int stone = counts.get(i);
			assertTrue(stone > 0 && Math.abs(counts.get(i + 1) - stone) <= 3 + stone / 4, broken);
		}
		assertEquals("sand SAND [1 fern]", trouble("sand", "sand "));

		// A real bed goes there, but not onto a fern.
		server.run("robot Steve use e2etrouble bed");
		server.run("robot Steve block right 162 -63 170 up");
		assertEquals("bed true true false", trouble("slept", "bed "));
		server.run("setblock 162 -62 170 air");
		server.run("robot Steve use e2etrouble bed fern");
		server.run("robot Steve block right 162 -63 170 up");
		assertEquals("bed false false true", trouble("slept", "bed "));

		assertTrue(trouble("mushroom", "mushroom ").matches("mushroom \\w+ true, rocks true"), server.allLines().getLast());
		assertEquals("planks true rock false", trouble("lava", "planks "));
		assertEquals("world true false true", trouble("world", "world "));

		// Without its script, a block waits where it is.
		String data = valueOf("customBlock(\"e2erock\").data().getAsString()");
		trouble("clear", null);
		Files.delete(scripts.resolve("Trouble.java"));
		server.run("script reload Trouble");
		server.run("setblock 170 -63 170 piston[facing=up]");
		server.run("setblock 170 -62 170 " + data);
		server.run("setblock 171 -63 170 redstone_block");
		server.run("robot Steve wait");
		server.send("robot Steve wait");
		server.waitFor("[Robot] Steve waited");
		assertEquals("[" + data + ", minecraft:air]", valueOf("Stream.of(-62, -61).map(y -> world(\"world\").getBlockAt(170, y, 170).getBlockData().getAsString()).toList()"));
		server.run("setblock 170 -62 170 stone destroy");
		assertEquals("0", valueOf("world(\"world\").getEntitiesByClass(Item.class).size()"));

		server.run("fill 160 -63 160 175 -60 175 air");
		server.run("robot Steve leave");
		for (Path each : List.of(scripts.resolve("Robot.java"), model)) Files.delete(each);
		assertEquals(0, server.stop());
		Files.delete(scripts.resolveSibling("blocks.yml"));
		server.start();
	}

	/** @param start of what it logs then, or null for nothing */
	private static String trouble(String what, String start) {
		server.send("robot Steve use e2etrouble " + what);
		return start == null ? null : after("[Trouble] ", server.waitFor("[Trouble] " + start));
	}

	/** The scripts from the docs that keep things of players. Nothing can get lost there, and nothing can be there twice. */
	@Test
	@Order(128)
	void auctionsAndGravesKeepEverything() throws Exception {
		loadRobot();
		load("Checks", """
				public class Checks extends Script {
					private final World world = world("world");

					@Override
					public void load() {
						playerCommand("e2ebag", (player, args) -> log(things(Stream.of(player.getInventory().getContents())) + " " + money(player) + " "
								+ player.calculateTotalExperiencePoints()));
						playerCommand("e2emenu", (player, args) -> log(Stream.of(player.getOpenInventory().getTopInventory().getContents())
								.filter(item -> item != null && item.getType() != Material.GOLD_INGOT)
								.map(item -> item.getType() + " " + item.getAmount() + " " + item.lore().stream().map(line -> plain(line)).toList()).toList()));
						// More than fit on one pile. Other plugins make things like that.
						playerCommand("e2epile", (player, args) -> player.getInventory().setItemInMainHand(ItemStack.of(Material.IRON_SWORD, 3)));
						playerCommand("e2efill", (player, args) -> {
							for (int slot = 0; slot < 36; slot++) player.getInventory().setItem(slot, ItemStack.of(Material.DIRT, 64));
						});
						playerCommand("e2erespawn", (player, args) -> {
							player.spigot().respawn();
							// Or nothing hurts for half a second.
							player.setNoDamageTicks(0);
							player.teleport(new Location(world, 104.5, -63, 104.5));
						});
						command("e2elies", (sender, args) -> log(things(world.getEntitiesByClass(Item.class).stream().map(Item::getItemStack)) + " "
								+ world.getEntitiesByClass(ExperienceOrb.class).stream().mapToInt(ExperienceOrb::getExperience).sum()));
						command("e2egraves", (sender, args) -> log(vars.keys("graves") + " " + world.getEntitiesByClass(Interaction.class).size() + " "
								+ world.getEntitiesByClass(ItemDisplay.class).size()));
						on(PlayerDeathEvent.class, EventPriority.LOW, event -> {
							if (vars.getBoolean("-keep")) event.setKeepInventory(true);
							if (vars.getBoolean("-keep")) event.getDrops().clear();
						});
					}

					private String things(Stream<ItemStack> items) {
						return items.filter(Objects::nonNull).map(item -> item.getType() + " " + item.getAmount()).sorted().toList().toString();
					}
				}
				""");
		for (String name : List.of("Alex", "Steve", "Eve")) {
			server.run("robot " + name + " join");
			server.run("gamemode survival " + name);
			server.run("clear " + name);
			server.run("experience set " + name + " 0 levels");
			server.run("experience set " + name + " 0 points");
			server.run("tp " + name + " 104.5 -63 104.5 0 90");
		}
		server.run("minecraft:kill @e[type=item]");
		server.run("minecraft:kill @e[type=experience_orb]");
		server.send("script run money(player(\"Steve\")).set(0); money(player(\"Alex\")).set(50); money(player(\"Eve\")).set(500)");
		server.waitFor("Done.");
		auctionKeepsEverything();
		for (String name : List.of("Alex", "Steve", "Eve")) server.run("clear " + name);
		gravesKeepEverything();
		for (String name : List.of("Alex", "Steve")) {
			server.run("clear " + name);
			server.run("robot " + name + " leave");
		}
		for (String name : List.of("Auction", "Graves", "Checks", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
		for (String name : List.of("Auction", "Graves")) Files.delete(scripts.resolveSibling("settings").resolve(name + ".yml"));
		server.send("script run vars.delete(\"money\"); vars.delete(\"auction\")");
		server.waitFor("Done.");
	}

	private static void auctionKeepsEverything() throws IOException {
		load("Auction", Examples.all().get("Auction"));
		for (String name : List.of("Alex", "Steve", "Eve")) heard(name);
		server.run("robot Steve use auction 100");
		assertEquals(List.of("Take what you want to sell in your hand. It doesn't work in creative mode."), heard("Steve"));
		server.run("give Steve diamond 5");
		server.run("robot Steve use auction 100");
		assertEquals(List.of("Others can buy it for $100 now."), heard("Steve"));
		assertEquals(List.of("[] $0 0"), checks("Steve use e2ebag"));

		server.run("robot Alex use auction");
		assertEquals("[DIAMOND 5 [$100 from Steve, ... left, Click to buy it]]", offers("Alex"));
		clicks("Alex", 0);
		assertEquals(List.of("You don't have $100."), heard("Alex"));
		server.send("script run money(player(\"Alex\")).set(1000)");
		server.waitFor("Done.");
		server.run("robot Alex use e2efill");
		server.run("robot Alex use auction");
		clicks("Alex", 0);
		assertEquals(List.of("You have no room for it."), heard("Alex"));
		server.run("clear Alex");
		heard("Alex");
		// Both want it at the same time.
		for (String name : List.of("Alex", "Eve")) server.run("robot " + name + " use auction");
		server.send("robot Alex click 0 left");
		clicks("Eve", 0);
		assertEquals(List.of("You bought it for $100."), heard("Alex"));
		assertEquals(List.of("It's gone already."), heard("Eve"));
		assertEquals(List.of("[DIAMOND 5] $900 0"), checks("Alex use e2ebag"));
		assertEquals(List.of("[] $500 0"), checks("Eve use e2ebag"));
		assertEquals(List.of("[] $100 0"), checks("Steve use e2ebag"));
		assertEquals(List.of("Alex bought something from you for $100."), heard("Steve"));

		// The seller isn't there, and the script loads again.
		server.run("robot Steve use e2epile");
		server.run("robot Steve use auction 10");
		server.run("give Steve bread 3");
		server.run("robot Steve use auction 20");
		server.run("robot Steve leave");
		load("Auction", Examples.all().get("Auction"));
		// There's room for just one more thing, and the swords stay together.
		server.run("robot Alex use e2efill");
		server.run("item replace entity Alex hotbar.4 with air");
		server.run("robot Alex use auction");
		assertEquals("[BREAD 3 [$20 from Steve, ... left, Click to buy it], IRON_SWORD 3 [$10 from Steve, ... left, Click to buy it]]", offers("Alex"));
		clicks("Alex", 1);
		server.run("clear Alex dirt");
		assertEquals(List.of("[IRON_SWORD 3] $890 0"), checks("Alex use e2ebag"));
		server.run("robot Steve returns");
		assertHas(heard("Steve"), "You sold things for $10 while you were away.");
		server.run("robot Steve use auction");
		assertEquals("[BREAD 3 [$20 from Steve, ... left, Click to take it back]]", offers("Steve"));
		clicks("Steve", 0);
		assertEquals(List.of("You have it back."), heard("Steve"));
		assertEquals(List.of("[BREAD 3] $110 0"), checks("Steve use e2ebag"));

		// Nobody wants it in time.
		Files.writeString(scripts.resolveSibling("settings").resolve("Auction.yml"), "most: 1\ntime: 1s\n");
		load("Auction", Examples.all().get("Auction"));
		server.run("robot Steve use auction 20");
		server.run("give Steve apple 2");
		heard("Steve");
		server.run("robot Steve use auction 20");
		assertEquals(List.of("You can't have more than 1 offers."), heard("Steve"));
		waitUntil(() -> {
			server.run("robot Eve use auction");
			return offers("Eve").equals("[]");
		});
		server.run("robot Steve use auction");
		assertEquals("[BREAD 3 [$20 from Steve, Nobody bought it, Click to take it back]]", offers("Steve"));
		clicks("Steve", 0);
		assertEquals(List.of("[APPLE 2, BREAD 3] $110 0"), checks("Steve use e2ebag"));
		assertEquals("[]", valueOf("vars.keys(\"auction.offers\")"));
	}

	private static String offers(String who) {
		return checks(who + " use e2emenu").getFirst().replaceAll("\\d[\\w ]* left", "... left");
	}

	/** Clicks in a menu, and waits until its code is done. */
	private static void clicks(String who, int slot) {
		server.send("robot " + who + " click " + slot + " left");
		server.send("robot " + who + " wait");
		server.waitFor("[Robot] " + who + " waited");
	}

	private static void gravesKeepEverything() throws Exception {
		load("Graves", Examples.all().get("Graves"));
		server.run("robot Eve leave");
		server.run("robot Steve use e2epile");
		server.run("give Steve diamond 5");
		server.run("item replace entity Steve armor.chest with iron_chestplate");
		server.run("experience set Steve 10 levels");
		assertEquals(List.of("[DIAMOND 5, IRON_CHESTPLATE 1, IRON_SWORD 3] $110 160"), checks("Steve use e2ebag"));
		heard("Steve");
		server.run("minecraft:kill Steve");
		assertHas(heard("Steve"), "Your things are in a grave at 104 -63 104 in world.");
		assertEquals(List.of("[] 0"), loggedBy("Checks", server.run("e2elies")));
		assertEquals("[104 -63 104 in world] 1 1", graves());
		assertEquals("true", valueOf("world(\"world\").createExplosion(new Location(world(\"world\"), 106.5, -62, 104.5), 4)"));
		server.run("robot Alex shown");
		server.run("robot Alex touch interaction right");
		assertTrue(loggedBy("Robot", server.run("robot Alex shown")).getLast().startsWith("Alex shown action bar This is Steve's grave. You can open it in "));
		assertEquals(List.of("[] $890 0"), checks("Alex use e2ebag"));
		// There's no room for anything, so it lies there.
		respawn();
		server.run("robot Steve use e2efill");
		server.run("robot Steve touch interaction right");
		waitUntil(() -> graves().equals("[] 0 0"));
		assertEquals(List.of("[DIAMOND 5, IRON_CHESTPLATE 1, IRON_SWORD 3] 0"), loggedBy("Checks", server.run("e2elies")));
		assertTrue(checks("Steve use e2ebag").getFirst().endsWith(" $110 160"));
		server.run("minecraft:kill @e[type=item]");
		server.run("clear Steve");
		server.run("experience set Steve 0 levels");

		// Two at the same place, and then the server restarts.
		for (String thing : List.of("bread 3", "apple 2")) {
			server.run("give Steve " + thing);
			server.run("minecraft:kill Steve");
			respawn();
		}
		assertEquals("[104 -62 104 in world, 104 -63 104 in world] 2 2", graves());
		for (String name : List.of("Alex", "Steve")) server.run("robot " + name + " leave");
		assertEquals(0, server.stop());
		server.start();
		for (String name : List.of("Alex", "Steve")) server.run("robot " + name + " returns");
		waitUntil(() -> graves().equals("[104 -62 104 in world, 104 -63 104 in world] 2 2"));
		// Now they're for everyone.
		server.send("script run vars.keys(\"graves\").forEach(id -> vars.set(\"graves.\" + id + \".age\", minutes(10)))");
		server.waitFor("Done.");
		for (String left : List.of(" 1 1", " 0 0")) {
			server.run("robot Alex touch interaction right");
			waitUntil(() -> graves().endsWith(left));
		}
		assertEquals(List.of("[APPLE 2, BREAD 3] $890 0"), checks("Alex use e2ebag"));

		// Nobody comes, so everything drops.
		server.run("give Steve cake");
		server.run("experience set Steve 1 levels");
		server.run("minecraft:kill Steve");
		respawn();
		server.send("script run vars.keys(\"graves\").forEach(id -> vars.set(\"graves.\" + id + \".age\", minutes(20)))");
		server.waitFor("Done.");
		waitUntil(() -> graves().equals("[] 0 0"));
		assertEquals(List.of("[CAKE 1] 7"), loggedBy("Checks", server.run("e2elies")));
		server.run("minecraft:kill @e[type=item]");
		server.run("minecraft:kill @e[type=experience_orb]");

		// In the air, in lava, in the void, and with nothing to keep.
		server.run("fill 109 -63 109 111 -61 111 stone");
		server.run("fill 110 -63 110 110 -61 110 lava");
		assertEquals("[104 -63 104 in world] 1 1", graveOf("104.5 -40 104.5"));
		assertEquals("[110 -60 110 in world] 1 1", graveOf("110.5 -63 110.5"));
		String spawn = valueOf("(int) world(\"world\").getSpawnLocation().getX() + \" \" + (int) world(\"world\").getSpawnLocation().getZ()");
		assertEquals(spawn, graveOf("104.5 -200 104.5").replaceFirst("\\[(-?\\d+) -?\\d+ (-?\\d+) in world].*", "$1 $2"));
		server.run("fill 109 -63 109 111 -61 111 air");
		server.run("minecraft:kill Steve");
		assertEquals("[] 0 0", graves());
		respawn();
		server.run("give Steve cake");
		server.send("script run vars.set(\"-keep\", true)");
		server.waitFor("Done.");
		server.run("minecraft:kill Steve");
		assertEquals("[] 0 0", graves());
		respawn();
		assertEquals(List.of("[CAKE 1] $110 0"), checks("Steve use e2ebag"));
	}

	/** Steve's game says that it's ready, or the server ignores clicks. */
	private static void respawn() {
		server.run("robot Steve use e2erespawn");
		heard("Steve");
	}

	private static String graves() {
		return loggedBy("Checks", server.run("e2egraves")).getFirst();
	}

	/** Dies there with a cake, says where the grave is, and takes it away. */
	private static String graveOf(String place) {
		server.run("give Steve cake");
		server.run("tp Steve " + place);
		server.run("minecraft:kill Steve");
		String graves = graves();
		respawn();
		server.send("script run vars.delete(\"graves\")");
		server.waitFor("Done.");
		waitUntil(() -> graves().equals("[] 0 0"));
		return graves;
	}

	/** Ore, huts and more in worlds that the game makes itself. */
	@Test
	@Order(127)
	void usualWorldsCanGetMoreThings() throws Exception {
		String extras = """
				public class Extras extends Script {
					private final Set<Biome> land = Set.of(Biome.PLAINS, Biome.FOREST, Biome.BIRCH_FOREST, Biome.TAIGA, Biome.SAVANNA, Biome.DESERT, Biome.DARK_FOREST);
					private ScriptBlock ruby;

					@Override
					public void load() {
						ruby = customBlock("e2eextra", "minecraft:stone");
						World wild = make("e2ewild", World.Environment.NORMAL);
						World nether = make("e2ewildnether", World.Environment.NETHER);
						Biome here = Biome.PLAINS;
						int start = 1024;
						// The first big piece of land
						search:
						for (; ; start += 64) {
							here = wild.getBiome(start, 80, 0);
							if (!land.contains(here)) continue;
							for (int x = 0; x <= 96; x += 32) for (int z = 0; z <= 192; z += 32) if (!wild.getBiome(start + x, 80, z).equals(here)) continue search;
							break;
						}
						int from = start / 16;
						Biome found = here;
						for (World world : List.of(wild, nether)) {
							terrain().scatter(0.3, "e2ehut").scatter(2, Material.ENCHANTING_TABLE)
									.ore(Material.EMERALD_BLOCK, 4, 5, 10, 40).ore(ruby, 2, 3).addTo(world);
						}
						terrain().biome(found).scatter(2, Material.BEACON).addTo(wild);
						terrain().biome(Biome.THE_VOID).scatter(5, Material.SPONGE).addTo(wild);

						command("e2eextras", "<world> <part:number>", (sender, args) -> count(world(args.text("world")), found, from, args.number("part")));
						log("found " + found.getKey().getKey() + " at " + start + ", " + wild.getPopulators().size() + " " + nether.getPopulators().size());
					}

					/** They're always the same, because in some there's only a sea of lava. */
					private static World make(String name, World.Environment like) {
						return new WorldCreator(name).environment(like).seed(1).createWorld();
					}

					private void count(World world, Biome biome, int from, int part) {
						Map<String, Integer> found = new TreeMap<>();
						Set<Material> below = new TreeSet<>();
						int least = 1000;
						int most = -1000;
						int lowest = 1000;
						int highest = -1000;
						for (int i = 0; i < 36; i++) {
							Chunk chunk = world.getChunkAt(from + i % 6, part * 6 + i / 6);
							for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) for (int y = world.getMinHeight(); y < world.getMaxHeight(); y++) {
								Block block = chunk.getBlock(x, y, z);
								Material type = block.getType();
								switch (type) {
									case EMERALD_BLOCK -> {
										least = Math.min(least, y);
										most = Math.max(most, y);
									}
									case ENCHANTING_TABLE -> {
										below.add(block.getRelative(BlockFace.DOWN).getType());
										if (block.getRelative(BlockFace.UP).isLiquid()) found.merge("under water", 1, Integer::sum);
										lowest = Math.min(lowest, y);
										highest = Math.max(highest, y);
									}
									case BEACON -> {
										if (!block.getBiome().equals(biome)) found.merge("wrong biome", 1, Integer::sum);
									}
									// Nobody needs these in the void.
									case SPONGE, OAK_PLANKS -> {}
									default -> {
										if (ruby.is(block)) found.merge("ruby", 1, Integer::sum);
										continue;
									}
								}
								found.merge(type.name().toLowerCase(), 1, Integer::sum);
							}
						}
						log(world.getName() + " " + found + ", ore from " + least + " to " + most + ", tables from " + lowest + " to " + highest + " on " + below);
					}
				}
				""";
		String hut = "area(world(\"world\"), 0, 200, 0, 4, 203, 4)";
		assertEquals("true", valueOf(hut + ".fill(Material.OAK_PLANKS); area(world(\"world\"), 1, 201, 1, 3, 202, 3).fill(Material.AIR); " + hut + ".save(\"e2ehut\"); "
				+ hut + ".fill(Material.AIR); true"));
		script("Extras", extras);
		int start = 0;
		// With a reload there are as many as before.
		for (int part = 0; part < 2; part++) {
			server.send("script reload Extras");
			String ready = after("[Extras] ", server.waitFor("[Extras] found "));
			Matcher found = Pattern.compile("found \\w+ at (\\d+), 1 1").matcher(ready);
			assertTrue(found.matches(), ready);
			start = Integer.parseInt(found.group(1));
			for (String world : List.of("e2ewild", "e2ewildnether")) {
				server.send("e2eextras " + world + " " + part);
				String text = after("[Extras] ", server.waitFor("[Extras] " + world + " "));
				Map<String, Integer> counts = new HashMap<>();
				for (var count : Pattern.compile("(\\w+)=(\\d+)").matcher(text).results().toList()) counts.put(count.group(1), Integer.valueOf(count.group(2)));
				Set<String> kinds = Set.of("emerald_block", "ruby", "enchanting_table", "oak_planks");
				assertEquals(world.equals("e2ewild") ? Stream.concat(kinds.stream(), Stream.of("beacon")).collect(Collectors.toSet()) : kinds, counts.keySet(), text);
				// 4 times 5 and 2 times 3 in 36 chunks
				assertTrue(counts.get("emerald_block") > 600 && counts.get("emerald_block") < 790, text);
				assertTrue(counts.get("ruby") > 170 && counts.get("ruby") < 260, text);
				assertTrue(counts.get("enchanting_table") > 45 && counts.get("enchanting_table") <= 72, text);
				if (world.equals("e2ewild")) assertTrue(counts.get("beacon") > 45 && counts.get("beacon") <= 72, text);
				Matcher heights = Pattern.compile(".*, ore from (\\d+) to (\\d+), tables from (\\d+) to (\\d+) on \\[(.*)]").matcher(text);
				assertTrue(heights.matches(), text);
				assertEquals("10", heights.group(1), text);
				assertTrue(Integer.parseInt(heights.group(2)) <= 40, text);
				// The nether has ground below ground.
				if (world.equals("e2ewildnether")) assertTrue(Integer.parseInt(heights.group(4)) - Integer.parseInt(heights.group(3)) > 25, text);
				assertFalse(Pattern.compile("LEAVES|LOG|PLANKS|WART").matcher(heights.group(5)).find(), text);
			}
		}

		Files.delete(scripts.resolve("Extras.java"));
		server.run("script reload Extras");
		assertEquals("0", valueOf("area(world(\"e2ewild\"), " + start + ", -60, 300, " + (start + 47) + ", 120, 347).blocks().stream().filter(block -> "
				+ "List.of(Material.EMERALD_BLOCK, Material.ENCHANTING_TABLE, Material.BEACON).contains(block.getType())).count()"));
		for (String world : List.of("e2ewild", "e2ewildnether")) server.run("script run deleteWorld(\"" + world + "\")");
		assertEquals(0, server.stop());
		Files.delete(scripts.resolveSibling("blocks.yml"));
		server.start();
	}

	@Test
	@Order(123)
	void browsersOpenPagesOfScripts() throws Exception {
		loadRobot();
		load("Pages", """
				public class Pages extends Script {
					record Online(int players, List<String> worlds) {}
					record Vote(String player, int stars) {}

					@Override
					public void load() {
						placeholder("e2eonline", () -> Bukkit.getOnlinePlayers().size() + " online");
						website("/top", visit -> {
							WebPage page = page("<gold>The richest");
							for (TopPlayer top : vars.top("e2ecoins", 10)) page.row(top.place() + ".", top.name(), top.value());
							return page.text("<lang:block.minecraft.diamond_ore> and %script_e2eonline%");
						});
						website("/player/<name>", visit -> {
							Player player = player(visit.get("name"));
							return player == null ? null : page(player.getName()).row(player, player.getLevel());
						});
						website("/api/online", visit -> new Online(Bukkit.getOnlinePlayers().size(), List.of(world("world").getName())));
						website("/api/vote", visit -> {
							if (!"secret".equals(visit.header("Authorization"))) return null;
							Vote vote = visit.body(Vote.class);
							log(vote.player() + " gives " + vote.stars());
							return "Thank you!";
						});
						website("/slow", visit -> {
							Thread.sleep(20);
							return "done at " + Bukkit.getCurrentTick();
						});
						playerCommand("e2elink", (player, args) -> {
							vars.of(player).set("e2ecoins", 12.5);
							log(webAddress(player, "/top"));
						});
						playerCommand("e2epoor", (player, args) -> vars.of(player).delete("e2ecoins"));
					}
				}
				""");
		server.run("robot Steve join");
		String address = loggedBy("Pages", server.run("robot Steve use e2elink")).getFirst();
		String port = valueOf("Bukkit.getPort()");
		assertEquals("http://localhost:" + port + "/top", address);

		String start = "http://localhost:" + port;
		String top = browse(to(start + "/top"));
		assertTrue(top.startsWith("200 text/html; charset=utf-8 <!doctype html>"), top);
		assertTrue(top.contains("""
				<h1><span style="color:#FFAA00">The richest</span></h1>
				<table>
				<tr><td>1.</td><td>Steve</td><td class="number">12.5</td></tr>
				</table>
				<p>Diamond Ore and 1 online</p>"""), top);
		assertTrue(browse(to(start + "/player/steve/")).contains("<td>Steve</td><td class=\"number\">0</td>"));
		String nothing = "404 text/plain; charset=utf-8 There's nothing here.";
		assertEquals(nothing, browse(to(start + "/player/Alex")));
		assertEquals(nothing, browse(to(start + "/")));
		assertEquals("200 application/json {\"players\":1,\"worlds\":[\"world\"]}", browse(to(start + "/api/online")));
		assertEquals("200", browse(to(start + "/script.java/monocraft.woff2")).substring(0, 3));

		BodyPublisher vote = BodyPublishers.ofString("{\"player\":\"Steve\",\"stars\":5}");
		assertEquals(nothing, browse(to(start + "/api/vote").POST(vote)));
		assertEquals("200 text/plain; charset=utf-8 Thank you!", browse(to(start + "/api/vote").header("Authorization", "secret").POST(vote)));
		server.waitFor("[Pages] Steve gives 5");
		assertEquals("400 text/plain; charset=utf-8 What you sent isn't JSON. It starts with 5 stars",
				browse(to(start + "/api/vote").header("Authorization", "secret").POST(BodyPublishers.ofString("5 stars"))));

		// The game goes on while a lot of people look at something slow.
		List<CompletableFuture<String>> many = new ArrayList<>();
		for (int i = 0; i < 10; i++) many.add(CompletableFuture.supplyAsync(() -> browse(to(start + "/slow"))));
		assertEquals(10, many.stream().map(CompletableFuture::join).distinct().count(), "only one in each tick");

		assertHas(server.run("script info Pages"), "Web pages: /api/online, /api/vote, /player/<name>, /slow, /top");
		assertTrue(status(Integer.parseInt(port)).contains("\"players\""));
		server.run("robot Steve use e2epoor");
		server.run("robot Steve leave");
		for (String name : List.of("Pages", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
		// Now there's only the game at this port again.
		assertThrows(IOException.class, () -> download(address));
		assertTrue(status(Integer.parseInt(port)).contains("\"players\""));
	}

	private static HttpRequest.Builder to(String address) {
		return HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(20));
	}

	/** Like "200 text/plain Hello". */
	private static String browse(HttpRequest.Builder request) {
		try {
			HttpResponse<String> answer = HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
			return answer.statusCode() + " " + answer.headers().firstValue("Content-Type").orElseThrow() + " " + answer.body();
		} catch (IOException | InterruptedException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void reloadAll() {
		server.send("script reload all");
		server.waitFor("]: Reloaded ");
	}

	private static void image(Path file, int width, int height) throws IOException {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		for (int x = 0; x < width; x++) image.setRGB(x, x % height, 0xffff0000);
		ImageIO.write(image, "png", file.toFile());
	}

	private static HttpResponse<byte[]> download(String address) throws Exception {
		return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(address)).build(), HttpResponse.BodyHandlers.ofByteArray());
	}

	private static String sha1(byte[] content) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(content));
	}

	/** What a game shows in its list of servers. */
	private static String status(int port) throws IOException {
		try (Socket socket = new Socket("localhost", port)) {
			ByteArrayOutputStream hello = new ByteArrayOutputStream();
			DataOutputStream data = new DataOutputStream(hello);
			data.write(new byte[] {0, 0, 9});
			data.writeBytes("localhost");
			data.writeShort(port);
			data.write(1);
			socket.getOutputStream().write(hello.size());
			socket.getOutputStream().write(hello.toByteArray());
			socket.getOutputStream().write(new byte[] {1, 0});
			// Its length, 0, and the length of the text. Each is one to three bytes long.
			return new String(socket.getInputStream().readNBytes(100), StandardCharsets.UTF_8);
		}
	}

	@Test
	@Order(115)
	void codeRunsRightAway() throws IOException {
		server.send("script run List.of(world(\"world\").getName(), players().size(), sender.getName(), player == null)");
		server.waitFor("= [world, 0, CONSOLE, true]");
		server.send("script run int a = 5; log(a); a * 2");
		server.waitFor("[run] 5");
		server.waitFor("= 10");
		server.send("script run brodcast(\"hi\")");
		server.waitFor("/script run: cannot find symbol: method brodcast(String). Did you mean broadcast?");
		server.send("script run later(1, () -> world(\"nowhere\").getName())");
		server.waitFor("Error in /script run (later): NullPointerException: ");

		server.send("script run every(2, () -> broadcast(\"<green>typed\")); command(\"e2etyped\", (sender, args) -> log(\"used\"))");
		server.waitFor("Done.");
		server.waitFor("typed");
		assertEquals(List.of("used"), loggedBy("run", server.run("e2etyped")));
		assertHas(server.run("script run"), "Stopped what the last code started.");
		assertUnknown("e2etyped");

		loadRobot();
		server.run("robot Steve join");
		server.run("op Steve");
		server.run("robot Steve heard");
		server.run("robot Steve use script run player.getName()");
		String refused = steveHeard();
		assertTrue(refused.startsWith("Operators can't run code or change scripts, because that can do anything on the server's computer."), refused);
		server.run("robot Steve leave");
		Files.writeString(scripts.resolveSibling("config.yml"), "reload-on-save: false\noperators-can-run-code: true\n");
		server.send("script reload all");
		server.waitFor("Reloaded 4 scripts in ");
		server.run("robot Steve join");
		server.send("robot Steve use script run log(\"hi from \" + player.getName()); sender == player");
		server.waitFor("[run] hi from Steve");
		assertEquals("= true", steveHeard());
		List<String> examples = Examples.typed();
		assertTrue(examples.size() > 3, examples.toString());
		for (String code : examples) {
			server.send("robot Steve use script run " + code);
			server.send("robot Steve use script run log(\"next\")");
			server.waitFor("[run] next");
			List<String> heard = loggedBy("Robot", server.run("robot Steve heard"));
			assertTrue(heard.stream().anyMatch(line -> line.startsWith("Steve heard = ")) || Collections.frequency(heard, "Steve heard Done.") == 2, code + ": " + heard);
		}

		server.run("deop Steve");
		server.run("robot Steve leave");
		Files.delete(scripts.resolve("Robot.java"));
		reloadOnSave(false);
		server.send("script reload all");
		server.waitFor("Reloaded 3 scripts in ");
	}

	/** The last thing. */
	private static String steveHeard() {
		return loggedBy("Robot", server.run("robot Steve heard")).getLast().replace("Steve heard ", "");
	}

	@Test
	@Order(120)
	void runtimeErrorsNameTheLineAndNothingElseBreaks() {
		List<String> said = server.run("e2efail x");
		assertHas(said, "Error in Main.java line 6 (/e2efail): NumberFormatException: For input string: \"x\"");
		assertHas(said, "at Main.lambda$load$");
		assertEquals(1, loggedBy("Main", server.run("e2ealias still works")).size());
	}

	@Test
	@Order(130)
	void aCompileErrorKeepsTheOldVersion() throws IOException {
		script("Main", MAIN.replace("log(\"v1 unloaded\");", "lgo(\"oops\");"));
		server.send("script reload Main");
		server.waitFor("Main.java line 15: cannot find symbol: method lgo(String). Did you mean log?");
		server.waitFor("    lgo(\"oops\");");
		server.waitFor("    ^");
		server.waitFor("Main didn't reload (1 error); the old version is still running.");
		assertEquals(List.of("v1 command got x"), loggedBy("Main", server.run("e2ealias x")));
		assertHas(server.run("script list"), "(the old version is running)");
	}

	@Test
	@Order(140)
	void aFailingLoadBringsTheOldVersionBack() throws IOException {
		script("Main", MAIN.replace("v1", "v2").replace("on(ServerCommandEvent.class", "int boom = 1 / 0;\n\t\ton(ServerCommandEvent.class"));
		server.send("script reload Main");
		server.waitFor("[Main] v1 unloaded");
		server.waitFor("Error in Main.java line 8 (load): ArithmeticException: / by zero");
		server.waitFor("Main failed to load; the old version was loaded again.");
		assertEquals(List.of("v1 event saw e2e x", "v1 command got x"), loggedBy("Main", server.run("e2e x")));
	}

	@Test
	@Order(150)
	void aReloadReplacesEverything() throws IOException {
		load("Main", MAIN.replace("v1", "v3"));
		assertEquals(List.of("v3 event saw e2e x", "v3 command got x"), loggedBy("Main", server.run("e2e x")));
	}

	@Test
	@Order(160)
	void aScriptThatNeverLoadsLeavesNothing() throws IOException {
		script("Half", """
				public class Half extends Script {
					@Override
					public void load() {
						command("half", (sender, args) -> log("half ran"));
						on(ServerCommandEvent.class, event -> log("half heard"));
						every(1, () -> log("half ticked"));
						later(1, () -> { throw new IllegalStateException("later"); });
						world("nowhere").getSpawnLocation();
					}
				}
				""");
		server.send("script reload Half");
		server.waitFor("Error in Half.java line 8 (load): NullPointerException: Cannot invoke \"org.bukkit.World.getSpawnLocation()\"");
		server.waitFor("Half failed to load.");
		assertUnknown("half");
		assertEquals(List.of(), loggedBy("Half", server.allLines()));
		Files.delete(scripts.resolve("Half.java"));
	}

	@Test
	@Order(170)
	void takenCommandsComeBack() throws IOException {
		assertHas(server.run("helpercmd"), "the helper's own command");
		assertHas(server.run("seed"), "Seed: ");
		load("Takes", """
				public class Takes extends Script {
					@Override
					public void load() {
						command("helpercmd", (sender, args) -> log("mine now"));
						command("seed", (sender, args) -> log("no seed"));
					}
				}
				""");
		assertEquals(List.of("mine now"), loggedBy("Takes", server.run("helpercmd")));
		assertHas(server.run("e2ehelper:helpercmd"), "the helper's own command");
		List<String> seed = server.run("seed");
		assertEquals(List.of("no seed"), loggedBy("Takes", seed));
		assertFalse(String.join("\n", seed).contains("Seed: "));
		server.run("script disable Takes");
		assertHas(server.run("helpercmd"), "the helper's own command");
		assertHas(server.run("seed"), "Seed: ");
	}

	@Test
	@Order(180)
	void commandsSurviveTheServersOwnReload() {
		server.send("minecraft:reload");
		server.waitFor("Reloading!");
		// It finishes on its own time.
		server.run("say wait");
		assertEquals(List.of("v3 event saw e2e x", "v3 command got x"), loggedBy("Main", server.run("e2e x")));
	}

	@Test
	@Order(190)
	void disablingRenamesTheFile() {
		List<String> said = server.run("script disable main");
		assertEquals(List.of("v3 unloaded"), loggedBy("Main", said));
		assertHas(said, "Disabled Main.");
		assertTrue(Files.exists(scripts.resolve("-Main.java")) && Files.notExists(scripts.resolve("Main.java")));
		assertUnknown("e2e x");
		server.send("script enable main");
		server.waitFor("Enabled Main in ");
		assertEquals(2, loggedBy("Main", server.run("e2e x")).size());
	}

	@Test
	@Order(195)
	void biomesNeedOneRestart() throws Exception {
		String skies = """
				public class Skies extends Script {
					private static String at(World world, int x, int y, int z) {
						return world.getBiome(x, y, z).getKey().toString();
					}

					@Override
					public void load() {
						ScriptBiome moon = customBiome("e2emoon").sky("#000000").fog("#0a0a14", 60).water("dark_purple").grass("#112233")
								.leaves("#445566").stars().noClouds().light("white").brightness(50).glow("#101010").particles(Particle.ASH, 1)
								.particles("#ff0000", 1).sound(Sound.AMBIENT_WARPED_FOREST_LOOP).music(Sound.MUSIC_END).snow()
								.mobs(EntityType.HUSK, EntityType.SHEEP, EntityType.SQUID, EntityType.COD, EntityType.BAT);
						ScriptBiome woods = customBiome("e2ewoods").like(Biome.DARK_FOREST).clouds("red").dry().noMobs();
						ScriptBiome rain = customBiome("e2erain").like(Biome.BASALT_DELTAS).rain();
						World world = world("world");
						Area area = area(world, 401, 0, 401, 410, 0, 410).fullHeight();
						area.biome(woods);
						Area big = area(world, 500, 0, 500, 579, 0, 579).fullHeight();
						big.biome(woods);
						World moonWorld = terrain().height(70).biome(moon).nature().world("e2emoon");
						log("moon " + at(moonWorld, 0, 70, 0) + ", woods " + at(world, 405, 64, 405) + " " + at(world, 405, 319, 405)
								+ ", " + area.blocks().stream().filter(block -> woods.is(block.getLocation())).count() + " of " + area.blocks().size()
								+ ", outside " + woods.is(new Location(world, 399, 64, 405)) + ", rain " + emptyWorld("e2erain", rain).getBiome(5, 5, 5).getKey());
						command("e2ebig", (sender, args) -> log(big.blocks().stream().filter(block -> !woods.is(block.getLocation())).count() + " missing"));
						command("e2eunload", (sender, args) -> {
							area.biome(Biome.PLAINS);
							log("woods " + at(world, 405, 64, 405));
							deleteWorld("e2emoon");
							deleteWorld("e2erain");
						});
					}
				}
				""";
		script("Skies", skies);
		server.send("script reload Skies");
		server.waitFor("Error in Skies.java line 19 (load): IllegalStateException: The server needs a restart before it knows the biome 'e2emoon'.");
		Path pack = server.plugins().resolveSibling("world/datapacks/script.java");
		String moon;
		try (Stream<Path> files = Files.walk(pack)) {
			List<Path> biomes = files.filter(file -> file.toString().endsWith(".json")).sorted().toList();
			assertEquals(List.of("e2emoon.json", "e2erain.json", "e2ewoods.json"), biomes.stream().map(file -> file.getFileName().toString()).toList());
			moon = Files.readString(biomes.getFirst());
		}
		assertTrue(moon.contains("\"minecraft:visual/sky_color\": \"#000000\"") && moon.contains("minecraft:husk"), moon);

		assertEquals(0, server.stop());
		server.start();
		assertHas(server.allLines(), "[Skies] moon script.java:e2emoon, woods script.java:e2ewoods script.java:e2ewoods, 38400 of 38400,"
				+ " outside false, rain script.java:e2erain");
		waitUntil(() -> loggedBy("Skies", server.run("e2ebig")).contains("0 missing"));
		assertHas(server.run("execute in minecraft:e2emoon run locate biome script.java:e2emoon"), "The nearest script.java:e2emoon is at ");

		script("Skies", skies.replace("#0a0a14", "#ffffff"));
		server.send("script reload Skies");
		server.waitFor("[Skies] The biome 'e2emoon' looks different after the next restart.");
		server.waitFor("Reloaded Skies");
		assertEquals(List.of("woods minecraft:plains"), loggedBy("Skies", server.run("e2eunload")));
		Files.delete(scripts.resolve("Skies.java"));
		server.run("script reload Skies");
	}

	@Test
	@Order(196)
	void picturesHangOnWalls() throws Exception {
		picture("e2elogo.png", 0xff0000, 0x007c00);
		loadRobot();
		load("Wall", """
				public class Wall extends Script {
					@Override
					public void load() {
						Location place = new Location(world("world"), 3, 5, 3);
						Picture logo = picture("e2elogo.png", 2).hang(place, BlockFace.SOUTH);
						playerCommand("e2emaps", (player, args) -> player.give(logo.items()));
						command("e2epaint", "<color>", (sender, args) -> {
							BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
							image.setRGB(0, 0, Integer.parseInt(args.text("color"), 16));
							picture("painted", image, 1).hang(place.clone().add(0, 3, 0), BlockFace.EAST);
						});
						command("e2eframes", (sender, args) -> world("world").getEntitiesByClass(ItemFrame.class).stream()
								.sorted(Comparator.comparing(frame -> frame.getLocation().getX() + frame.getLocation().getY() * 100)).forEach(frame -> {
									Block block = frame.getLocation().getBlock();
									log(block.getX() + " " + block.getY() + " " + block.getZ() + " " + frame.getFacing() + (frame.isVisible() ? " visible " : " ")
											+ ((MapMeta) frame.getItem().getItemMeta()).getMapView().getId());
								}));
					}
				}
				""");
		server.run("robot Steve join");
		List<String> ids = List.of(valueOf("vars.getList(\"picture-maps.Wall.e2elogo_png 2\")").replaceAll("[\\[\\]]", "").split(", "));
		assertEquals(2, ids.size(), ids.toString());
		String left = ids.get(0) + " #ff0000 #ff0000";
		String right = ids.get(1) + " #007c00 #007c00";
		waitUntil(() -> maps().equals(List.of(left, right)));
		List<String> frames = List.of("3 5 3 SOUTH " + ids.get(0), "4 5 3 SOUTH " + ids.get(1));
		assertEquals(frames, loggedBy("Wall", server.run("e2eframes")));

		// There's no wall. The game looks for one every 5 seconds.
		server.send("script run steps(() -> { pause(ticks(110)); log(\"waited\"); })");
		server.waitFor("[run] waited");
		for (String mode : List.of("survival", "creative")) {
			server.run("gamemode " + mode + " Steve");
			for (String button : List.of("left", "right")) server.run("robot Steve touch item_frame " + button);
			assertEquals(frames, loggedBy("Wall", server.run("e2eframes")));
		}
		server.run("robot Steve use e2emaps");
		assertEquals("[FILLED_MAP, FILLED_MAP]", valueOf("Stream.of(player(\"Steve\").getInventory().getStorageContents()).filter(Objects::nonNull).map(ItemStack::getType).toList()"));

		server.run("e2epaint ffffff");
		String painted = valueOf("vars.getList(\"picture-maps.Wall.painted 1\")").replaceAll("[\\[\\]]", "");
		waitUntil(() -> maps().equals(List.of(left, right, painted + " #ffffff #ffffff")));
		server.run("e2epaint ff0000");
		waitUntil(() -> maps().equals(List.of(left, right, painted + " #ff0000 #ff0000")));
		assertEquals(Stream.concat(frames.stream(), Stream.of("3 8 3 EAST " + painted)).toList(), loggedBy("Wall", server.run("e2eframes")));
		assertHas(server.run("script info Wall"), "Also: 2 pictures");

		picture("e2elogo.png", 0xffffff, 0x007c00);
		server.send("script reload Wall");
		server.waitFor("Reloaded Wall");
		assertEquals(frames, loggedBy("Wall", server.run("e2eframes")));
		waitUntil(() -> maps().contains(ids.get(0) + " #ffffff #ffffff"));

		assertEquals(0, server.stop());
		server.start();
		server.run("robot Steve join");
		waitUntil(() -> maps().equals(List.of(ids.get(0) + " #ffffff #ffffff", right)));
		assertEquals(frames, loggedBy("Wall", server.run("e2eframes")));

		Files.delete(scripts.resolve("Wall.java"));
		server.run("script reload Wall");
		assertEquals("0", valueOf("world(\"world\").getEntitiesByClass(ItemFrame.class).size()"));
		assertEquals("[]", valueOf("Bukkit.getMap(" + ids.getFirst() + ").getRenderers()"));
		server.run("clear Steve");
		server.run("gamemode survival Steve");
		server.run("robot Steve leave");
		Files.delete(scripts.resolve("Robot.java"));
		server.run("script reload Robot");
	}

	/** What's on the maps that Steve's game knows. */
	private static List<String> maps() {
		return loggedBy("Robot", server.run("robot Steve maps")).stream().map(line -> line.replace("Steve maps ", "")).toList();
	}

	/** Saves one that's two maps wide, each with its color. */
	private static void picture(String file, int left, int right) throws IOException {
		BufferedImage image = new BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB);
		for (int x = 0; x < 20; x++) for (int y = 0; y < 10; y++) image.setRGB(x, y, x < 10 ? left : right);
		ImageIO.write(image, "png", scripts.resolveSibling("pictures/" + file).toFile());
	}

	@Test
	@Order(197)
	void gamesPutThingsAway() throws Exception {
		loadRobot();
		load("Keep", """
				public class Keep extends Script {
					private Player richie() {
						return player("Richie");
					}

					@Override
					public void load() {
						command("e2erich", (sender, args) -> {
							PlayerInventory inventory = richie().getInventory();
							inventory.clear();
							inventory.setItem(0, item("DIAMOND_SWORD[enchantments={sharpness:3}]"));
							inventory.setItem(20, item("STONE 40"));
							inventory.setHelmet(item("IRON_HELMET"));
							inventory.setItemInOffHand(item("SHIELD"));
							inventory.setHeldItemSlot(4);
							richie().setLevel(7);
							richie().setExp(0.5f);
							richie().setHealth(11);
							richie().setFoodLevel(9);
							richie().setSaturation(1.5f);
							effect(richie(), PotionEffectType.SPEED, minutes(10), 2);
							richie().setGameMode(GameMode.CREATIVE);
							richie().setFlying(true);
							richie().setWalkSpeed(0.3f);
							richie().teleport(new Location(world("world"), 5.5, 10, 6.5, 90, 20));
						});
						command("e2egame", (sender, args) -> {
							putAway(richie());
							log(state(richie()));
							richie().teleport(new Location(world("world_nether"), 0.5, 100, 0.5));
							richie().give(item("GOLDEN_SWORD"));
							richie().setLevel(1);
						});
						command("e2eback", (sender, args) -> log(giveBack(richie())));
						command("e2estate", (sender, args) -> log(state(richie())));
						command("e2erespawn", (sender, args) -> richie().spigot().respawn());
						on(PlayerDeathEvent.class, event -> log("dead " + giveBack(event.getPlayer()) + " " + state(event.getPlayer())));
					}

					private static String state(Player player) {
						List<String> items = new ArrayList<>();
						ItemStack[] all = player.getInventory().getContents();
						for (int i = 0; i < all.length; i++) {
							if (all[i] != null) items.add(i + "=" + all[i].getAmount() + " " + all[i].getType() + all[i].getEnchantments().values());
						}
						Location place = player.getLocation();
						return items + " " + place.getWorld().getName() + " " + place.getX() + " " + place.getY() + " " + place.getZ() + " " + place.getYaw()
								+ " " + player.getGameMode() + " " + player.isFlying() + " " + player.getWalkSpeed() + " " + player.getHealth()
								+ " " + player.getFoodLevel() + " " + player.getSaturation() + " " + player.getLevel() + " " + player.getExp()
								+ " " + player.getInventory().getHeldItemSlot()
								+ " " + player.getActivePotionEffects().stream().map(effect -> effect.getType().getKey() + " " + effect.getAmplifier()).toList();
					}
				}
				""");
		server.run("robot Richie join");
		server.run("e2erich");
		String rich = "[0=1 DIAMOND_SWORD[3], 20=40 STONE[], 39=1 IRON_HELMET[], 40=1 SHIELD[]] world 5.5 10.0 6.5 90.0"
				+ " CREATIVE true 0.3 11.0 9 1.5 7 0.5 4 [minecraft:speed 1]";
		String fresh = "[] world 5.5 10.0 6.5 90.0 SURVIVAL false 0.2 20.0 20 5.0 0 0.0 4 []";
		assertEquals(List.of(rich), loggedBy("Keep", server.run("e2estate")));
		assertEquals(List.of(fresh), loggedBy("Keep", server.run("e2egame")));
		assertEquals(List.of("true"), loggedBy("Keep", server.run("e2eback")));
		assertEquals(List.of(rich), loggedBy("Keep", server.run("e2estate")));
		assertEquals(List.of("false"), loggedBy("Keep", server.run("e2eback")));

		// Someone who leaves gets it back before the server saves them.
		server.run("e2egame");
		server.run("robot Richie leave");
		server.run("robot Richie returns");
		assertEquals(List.of(rich), loggedBy("Keep", server.run("e2estate")));

		server.run("e2egame");
		server.send("script reload Keep");
		server.waitFor("Reloaded Keep");
		assertEquals(List.of(rich), loggedBy("Keep", server.run("e2estate")));

		// The inventory falls down when someone dies, so it only comes back after that.
		server.run("e2egame");
		// Nothing hurts them until their game knows that they're in another world.
		server.run("robot Richie heard");
		String died = loggedBy("Keep", server.run("kill Richie")).getFirst();
		assertTrue(died.startsWith("dead true [0=1 GOLDEN_SWORD[]] world_nether"), died);
		server.run("e2erespawn");
		assertEquals(List.of(rich), loggedBy("Keep", server.run("e2estate")));

		server.run("e2egame");
		server.run("save-all flush");
		server.crash();
		server.start();
		server.run("robot Richie returns");
		assertEquals(List.of(rich), loggedBy("Keep", server.run("e2estate")));
		assertEquals("0", valueOf("player(\"Richie\").getPersistentDataContainer().getKeys().size()"));

		// When the server stops, everyone still has to get theirs.
		server.run("e2egame");
		assertEquals(0, server.stop());
		server.start();
		server.run("robot Richie returns");
		assertEquals(List.of(rich), loggedBy("Keep", server.run("e2estate")));
		server.run("robot Richie leave");
		for (String name : List.of("Keep", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	@Test
	@Order(198)
	void cutscenesShowPlaces() throws Exception {
		loadRobot();
		load("Film", """
				public class Film extends Script {
					@Override
					public void load() {
						Location middle = new Location(world("world"), 100.5, 80, 100.5);
						playerCommand("e2estart", (player, args) -> {
							player.setGameMode(GameMode.ADVENTURE);
							player.setAllowFlight(true);
							player.teleport(new Location(world("world"), 5.5, 10, 6.5, 90, 20));
						});
						playerCommand("e2efilm", (player, args) -> {
							cutscene(player, ticks(40), circle(middle, 10, 20)).lookAt(middle).onEnd(() -> log("over " + state(player)));
							log(state(player));
						});
						playerCommand("e2elong", (player, args) -> cutscene(player, minutes(5), circle(middle, 10, 20)).onEnd(() -> log("over " + state(player))));
						playerCommand("e2eskip", (player, args) -> cutscene(player, minutes(5), circle(middle, 10, 20)).canSkip().onEnd(() -> log("over " + state(player))));
						playerCommand("e2enether", (player, args) ->
								cutscene(player, ticks(20), new Location(world("world_nether"), 0.5, 100, 0.5)).onEnd(() -> log("over " + state(player))));
						playerCommand("e2elook", (player, args) -> {
							player.setGameMode(GameMode.SPECTATOR);
							player.setSpectatorTarget(world("world").spawn(player.getLocation(), ArmorStand.class, stand -> {
								stand.setPersistent(false);
								stand.setGravity(false);
							}));
						});
						command("e2ewhere", (sender, args) -> log(state(player("Steve"))));
						command("e2erise", (sender, args) -> player("Steve").spigot().respawn());
						command("e2edisplays", (sender, args) -> log("displays " + world("world").getEntitiesByClass(ItemDisplay.class).size()));
					}

					private static String state(Player player) {
						Location place = player.getLocation();
						Entity view = player.getSpectatorTarget();
						return place.getWorld().getName() + " " + place.getX() + " " + place.getY() + " " + place.getZ() + " " + place.getYaw() + " " + player.getGameMode()
								+ " " + player.getAllowFlight() + (view == null ? "" : " through " + view.getType());
					}
				}
				""");
		String before = "world 5.5 10.0 6.5 90.0 ADVENTURE true";
		server.run("robot Steve join");
		server.run("robot Steve use e2estart");
		steveShown();
		assertEquals(List.of("world 110.5 80.0 100.5 90.0 SPECTATOR true"), loggedBy("Film", server.run("robot Steve use e2efilm")));
		server.waitFor("over " + before);
		assertEquals(List.of("view of item_display at 90 degrees", "view of its own"), steveShown());
		String flight = loggedBy("Robot", server.run("robot Steve flight")).getFirst();
		// All turns are the same, so it doesn't shake.
		assertTrue(flight.matches("Steve flight (39|40) turns, 8\\.[4-6] to 8\\.[5-7] degrees"), flight);
		assertEquals(List.of("displays 0"), loggedBy("Film", server.run("e2edisplays")));

		// Nobody can look away, except when they can skip it.
		server.run("robot Steve use e2elong");
		waitUntilSteveWatches();
		server.run("robot Steve press sneak");
		server.run("robot Steve wait");
		server.waitFor("Steve waited");
		assertTrue(steveIs().endsWith("SPECTATOR true through ITEM_DISPLAY"), steveIs());
		server.run("robot Steve press stand");
		server.run("robot Steve use e2eskip");
		waitUntilSteveWatches();
		server.send("robot Steve press sneak");
		server.waitFor("over " + before);
		server.run("robot Steve press stand");

		server.send("robot Steve use e2enether");
		server.waitFor("over " + before);

		// What others do with them stays.
		server.run("robot Steve use e2elong");
		waitUntilSteveWatches();
		server.send("tp Steve 20.5 70 20.5");
		server.waitFor("over world 20.5 70.0 20.5");
		assertTrue(steveIs().endsWith(" ADVENTURE true"), steveIs());
		server.run("robot Steve use e2estart");
		server.run("robot Steve use e2elong");
		waitUntilSteveWatches();
		server.send("gamemode creative Steve");
		server.waitFor("over world 5.5 10.0 6.5 90.0 CREATIVE true");

		// Someone who dies is alive again without it. Then nobody can fly any more, but that's always so.
		server.run("robot Steve use e2estart");
		server.run("robot Steve use e2elong");
		waitUntilSteveWatches();
		server.run("robot Steve heard");
		server.send("kill Steve");
		server.waitFor("over ");
		server.run("e2erise");
		assertTrue(steveIs().endsWith(" ADVENTURE false"), steveIs());

		// Leaving, a reload, a crash and a stop all bring them back. The server itself forgets who can fly when they leave.
		String returned = "world 5.5 10.0 6.5 90.0 ADVENTURE false";
		server.run("robot Steve use e2estart");
		server.run("robot Steve leave");
		server.run("robot Steve returns");
		assertEquals(returned, steveIs());
		server.run("robot Steve use e2elong");
		waitUntilSteveWatches();
		server.run("robot Steve leave");
		server.run("robot Steve returns");
		assertEquals(returned, steveIs());
		server.run("robot Steve use e2estart");
		server.run("robot Steve use e2elong");
		waitUntilSteveWatches();
		server.send("script reload Film");
		server.waitFor("Reloaded Film");
		assertEquals(before, steveIs());

		// Someone who looks through something else already.
		server.run("robot Steve use e2elook");
		String looks = "world 5.5 10.0 6.5 90.0 SPECTATOR true";
		assertEquals(looks + " through ARMOR_STAND", steveIs());
		server.run("robot Steve use e2elong");
		waitUntilSteveWatches();
		server.send("script reload Film");
		server.waitFor("Reloaded Film");
		assertEquals(looks, steveIs());
		server.run("robot Steve use e2estart");
		server.run("robot Steve use e2elong");
		waitUntilSteveWatches();
		server.run("save-all flush");
		server.crash();
		server.start();
		server.run("robot Steve returns");
		assertEquals(before, steveIs());
		assertEquals("0", valueOf("player(\"Steve\").getPersistentDataContainer().getKeys().size()"));
		assertEquals(List.of("displays 0"), loggedBy("Film", server.run("e2edisplays")));
		server.run("robot Steve use e2elong");
		waitUntilSteveWatches();
		assertEquals(0, server.stop());
		server.start();
		server.run("robot Steve returns");
		assertEquals(returned, steveIs());
		server.run("robot Steve leave");
		for (String name : List.of("Film", "Robot")) {
			Files.delete(scripts.resolve(name + ".java"));
			server.run("script reload " + name);
		}
	}

	private static String steveIs() {
		return loggedBy("Film", server.run("e2ewhere")).getFirst();
	}

	private static void waitUntilSteveWatches() {
		waitUntil(() -> steveIs().endsWith("through ITEM_DISPLAY"));
	}

	@Test
	@Order(200)
	void variablesSurviveARestart() throws Exception {
		script("Vars", """
				import org.bukkit.enchantments.Enchantment;

				public class Vars extends Script {
					@Override
					public void load() {
						if (!vars.has("test")) {
							ItemStack sword = new ItemStack(Material.DIAMOND_SWORD, 1);
							sword.editMeta(meta -> {
								meta.displayName(text("<red>Excalibur"));
								meta.addEnchant(Enchantment.SHARPNESS, 5, true);
							});
							vars.set("test.item", sword);
							vars.set("test.place", new Location(world("world"), 1.5, 70, -3, 90, 10));
							vars.set("test.list", List.of("a", 2, 0.5));
							vars.set("-memory", new Object());
						}
						// What a crash would leave.
						org.bukkit.scoreboard.Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
						if (vars.getInt("test.loads") == 0) {
							board.registerNewTeam("e2eold");
							org.bukkit.scoreboard.Team tag = board.registerNewTeam("script.java:Ghost");
							tag.displayName(text("e2eold"));
							tag.addEntry("Ghost");
						}
						log("team " + board.getEntryTeam("Ghost").getName() + " " + board.getTeams().size());
						ScriptMob<Cow> cow = customMob("e2ecow", Cow.class, "Old cow", each -> each.setAI(false));
						command("e2ecows", (sender, args) -> log(cow.all().size() + " cows"));
						World kept = emptyWorld("e2ekept");
						if (vars.getInt("test.loads") == 0) {
							world("world").setChunkForceLoaded(5, 5, true);
							cow.spawn(new Location(world("world"), 88.5, -63, 88.5));
							kept.getBlockAt(0, 70, 0).setType(Material.DIAMOND_BLOCK);
							Player steve = player("Steve");
							steve.teleport(emptyWorld("e2enotkept").getSpawnLocation().add(500, 0, 500));
						}
						command("e2ewhere", (sender, args) -> {
							Player steve = player("Steve");
							log(kept.getBlockAt(0, 70, 0).getType() + " " + steve.getWorld().getName() + " " + steve.getLocation().getBlockX());
						});
						log("loads " + vars.add("test.loads", 1) + ", memory " + vars.has("-memory"));
						log("item " + vars.getItemStack("test.item"));
						log("place " + vars.getLocation("test.place") + " list " + vars.getList("test.list"));
					}
				}
				""");
		loadRobot();
		server.run("robot Steve join");
		server.send("script reload Vars");
		server.waitFor("[Vars] loads 1, memory true");
		String item = after("[Vars] ", server.waitFor("[Vars] item "));
		String place = after("[Vars] ", server.waitFor("[Vars] place "));
		assertTrue(item.contains("DIAMOND_SWORD") && item.contains("Excalibur"), item);
		assertTrue(place.contains("x=1.5,y=70.0,z=-3.0") && place.contains("list [a, 2, 0.5]"), place);
		assertHas(server.run("script save"), "Saved the variables.");
		String saved = Files.readString(server.plugins().resolve("script.java/variables.yml"));
		assertTrue(saved.contains("test.loads: 1") && !saved.contains("memory"), saved);
		assertEquals(List.of("DIAMOND_BLOCK e2enotkept 500"), loggedBy("Vars", server.run("e2ewhere")));

		// Steve is still there when the server stops.
		Files.delete(scripts.resolve("Robot.java"));
		assertEquals(0, server.stop());
		assertTrue(server.allLines().stream().anyMatch(line -> line.contains("[Main] v3 unloaded")));
		server.start();
		// It printed these before "Done", so look back.
		List<String> restarted = server.allLines();
		assertHas(restarted, "[Vars] loads 2, memory false");
		assertHas(restarted, "[Vars] team e2eold 1");
		assertEquals(2, restarted.stream().filter(line -> line.endsWith("[Vars] " + item)).count());
		assertEquals(2, restarted.stream().filter(line -> line.endsWith("[Vars] " + place)).count());
		waitUntil(() -> loggedBy("Vars", server.run("e2ecows")).contains("1 cows"));
		server.run("minecraft:kill @e[type=cow]");
		server.run("forceload remove all");

		loadRobot();
		server.run("robot Steve join");
		// Nothing loaded the world where he was.
		assertEquals(List.of("DIAMOND_BLOCK world 0"), loggedBy("Vars", server.run("e2ewhere")));
		server.run("robot Steve leave");
		Files.delete(scripts.resolve("Robot.java"));
		server.run("script reload Robot");
	}

	@Test
	@Order(210)
	void allScriptsLoadWhenTheServerStarts() {
		String loaded = server.allLines().stream().filter(line -> line.contains("[script.java] Loaded ")).toList().getLast();
		assertTrue(Pattern.compile("Loaded 4 scripts in \\d+ ms\\.$").matcher(loaded).find(), loaded);
		assertHas(server.run("script list"), "Loaded (4): Main, Tasks, Uses, Vars");
		assertEquals(2, loggedBy("Main", server.run("e2e x")).size());
	}

	@Test
	@Order(220)
	void reloadAllFollowsTheFolder() throws IOException {
		Files.delete(scripts.resolve("Tasks.java"));
		Files.delete(scripts.resolve("Uses.java"));
		script("Vars", "class Vars");
		script("Main", MAIN.replace("v1", "v4"));
		server.send("script reload all");
		server.waitFor("Vars.java line 1: reached end of file while parsing");
		String result = server.waitFor("Reloaded 1 script in ");
		assertTrue(result.endsWith(" 1 failed: Vars."), result);
		assertEquals(List.of("v4 event saw e2e x", "v4 command got x"), loggedBy("Main", server.run("e2e x")));
	}

	@Test
	@Order(230)
	void worksAfterBukkitsReload() {
		server.send("bukkit:reload confirm");
		server.waitFor("[Main] v4 unloaded");
		server.waitFor("Loaded 1 script in ");
		server.waitFor("Reload complete.");
		assertEquals(List.of("v4 event saw e2e x", "v4 command got x"), loggedBy("Main", server.run("e2e x")));
	}

	@Test
	@Order(240)
	void savingAScriptIsEnough() throws Exception {
		Files.delete(scripts.resolve("Vars.java"));
		Path config = scripts.resolveSibling("config.yml");
		Files.delete(config);
		server.send("script reload all");
		server.waitFor("Reloaded 1 script in ");
		assertTrue(Files.readString(config).contains("reload-on-save: true"));

		String text = """
				public class Saved extends Script {
					@Override
					public void load() {
						command("e2esaved", (sender, args) -> log(Words.HELLO + " 1"));
					}
				}
				""";
		Path words = scripts.resolveSibling("shared").resolve("Words.java");
		Files.writeString(words, "class Words { static final String HELLO = \"hello\"; }");
		script("Saved", text);
		server.waitFor("Reloaded the shared code and 1 script in ");
		assertEquals(List.of("hello 1"), loggedBy("Saved", server.run("e2esaved")));
		script("Saved", text.replace("1", "2"));
		server.waitFor("Reloaded Saved in ");
		assertEquals(List.of("hello 2"), loggedBy("Saved", server.run("e2esaved")));
		Files.writeString(words, "class Words { static final String HELLO = \"bye\"; }");
		server.waitFor("Reloaded the shared code and 1 script in ");
		assertEquals(List.of("bye 2"), loggedBy("Saved", server.run("e2esaved")));
		Files.delete(scripts.resolve("Saved.java"));
		server.waitFor("Saved.java is gone, so Saved was unloaded.");
		assertUnknown("e2esaved");
		Files.delete(words);
		server.waitFor("Reloaded the shared code in ");
	}

	@Test
	@Order(241)
	void savingSettingsIsEnough() throws IOException {
		reloadOnSave(true);
		server.send("script reload all");
		server.waitFor("Reloaded ");
		script("Shop", """
				public class Shop extends Script {
					private record Offer(Material item, int amount, Component text) {}

					private final int goal = setting("goal", 10, "How many points", "you need");
					private final long pause = ticks(setting("pause", "30s"));
					private final Sound sound = setting("sounds.done", Sound.ENTITY_PLAYER_LEVELUP);
					private final Location spawn = setting("spawn", new Location(world("world"), 0.5, 70, 0));
					private final World arena = setting("arena", world("world"));
					private final ItemStack prize = setting("prize", item(Material.STICK, "<gold>Wand"));
					private final List<Offer> offers = setting("offers", List.of(new Offer(Material.BREAD, 3, text("<gold>Bread"))));
					private final Map<Material, Double> prices = setting("prices", Map.of(Material.STONE, 1.5));

					@Override
					public void load() {
						log(goal + " " + pause + " " + Registry.SOUNDS.getKey(sound) + " " + spawn.getY() + " " + arena.getName());
						log(prize.getType() + " " + plain(prize.effectiveName()) + " " + prize.getAmount() + " " + prices);
						for (Offer offer : offers) log(offer.item() + " " + offer.amount() + " " + plain(offer.text()));
					}
				}
				""");
		String first = server.waitFor("[Shop] 10 600 minecraft:entity.player.levelup 70.0 world");
		assertTrue(first.endsWith("world"), first);
		server.waitFor("[Shop] STICK Wand 1 {STONE=1.5}");
		server.waitFor("[Shop] BREAD 3 Bread");
		server.waitFor("Loaded Shop in ");
		Path file = scripts.resolveSibling("settings").resolve("Shop.yml");
		String text = Files.readString(file);
		assertTrue(text.startsWith("""
				# The settings of Shop.java. When you save this file, the script loads again.

				# How many points
				# you need
				goal: 10

				pause: 30s

				sounds:
				  done: minecraft:entity.player.levelup

				spawn:
				  ==: org.bukkit.Location
				"""), text);
		assertTrue(text.endsWith("""

				offers:
				- item: BREAD
				  amount: 3
				  text: <gold>Bread

				prices:
				  STONE: 1.5
				"""), text);

		Files.writeString(file, """
				goal: 20 # more
				pause: 1h30m
				spawn:
				  ==: org.bukkit.Location
				  world: world
				  x: 1
				  y: 80
				  z: 1
				arena: world_nether
				sounds: {done: block.bell.use}
				offers:
				- {item: cake, amount: 1, text: <red>Cake}
				- item: iron ingot
				  amount: 2
				  text: Iron
				prices: {dirt: 1, STONE: 2}
				""");
		server.waitFor("[Shop] 20 108000 minecraft:block.bell.use 80.0 world_nether");
		server.waitFor("[Shop] STICK Wand 1 {DIRT=1.0, STONE=2.0}");
		server.waitFor("[Shop] CAKE 1 Cake");
		server.waitFor("[Shop] IRON_INGOT 2 Iron");
		server.waitFor("Reloaded Shop in ");

		Files.delete(scripts.resolve("Shop.java"));
		server.waitFor("Shop.java is gone, so Shop was unloaded.");
	}

	@Test
	@Order(242)
	void loadingOnSaveCanBeOff() throws Exception {
		reloadOnSave(false);
		server.run("script reload all");
		server.waitFor("Reloaded 1 script in ");
		int before = server.allLines().size();
		script("Saved", """
				public class Saved extends Script {
					@Override
					public void load() {}
				}
				""");
		Thread.sleep(2500);
		assertEquals(before, server.allLines().size(), String.join("\n", server.allLines().subList(before, server.allLines().size())));
		Files.delete(scripts.resolve("Saved.java"));
	}

	private static void reloadOnSave(boolean on) throws IOException {
		Path config = scripts.resolveSibling("config.yml");
		Files.createDirectories(config.getParent());
		Files.writeString(config, "reload-on-save: " + on + "\n");
	}

	@Test
	@Order(250)
	void everyExampleLoads() throws IOException {
		// One of them puts these blocks into its world.
		server.run("script run area(world(\"world\"), 0, 200, 0, 3, 203, 3).save(\"ruin\")");
		// The last one is what the command for hanging up pictures gets below.
		for (String file : List.of("logo.png", "sale.png", "text")) picture(file, 0xff0000, 0x007c00);
		Map<String, String> examples = Examples.all();
		Path pack = scripts.resolveSibling("pack");
		for (MatchResult file : Pattern.compile("\"(\\w+)\\.(png|ogg|json|bbmodel)\"").matcher(String.join("\n", examples.values())).results().toList()) {
			Path place = pack.resolve(file.group(1) + "." + file.group(2));
			switch (file.group(2)) {
				case "png" -> image(place, file.group(1).equals("suit_worn") ? 64 : 16, file.group(1).equals("suit_worn") ? 32 : 16);
				case "ogg" -> Files.writeString(place, "OggS ...");
				// The docs have a robot to download.
				case "bbmodel" -> Files.write(place, file.group(1).equals("robot") ? Files.readAllBytes(Path.of("docs/public/robot.bbmodel")) : FakeProject.box().bytes());
				default -> Files.writeString(place, "{\"elements\": []}");
			}
		}
		Files.createDirectory(scripts.resolve("examples"));
		// One uses LuckPerms, which isn't on this server, and the biome of the other one needs a restart.
		examples.keySet().removeAll(Set.of("Rank", "Moonlight"));
		long count = examples.size() + Stream.of("Main", "Robot").filter(name -> Files.exists(scripts.resolve(name + ".java"))).count();
		for (Map.Entry<String, String> example : examples.entrySet()) script("examples/" + example.getKey(), example.getValue());
		for (Map.Entry<String, String> file : Examples.shared().entrySet()) Files.writeString(scripts.resolveSibling(file.getKey() + ".java"), file.getValue());
		Files.writeString(scripts.resolveSibling("config.yml"), "reload-on-save: false\n" + Examples.config());
		server.send("script reload all");
		String result = server.waitFor("]: Reloaded ");
		assertTrue(Pattern.compile("Reloaded " + count + " scripts in \\d+ ms\\.$").matcher(result).find(), result);
		for (Map.Entry<String, String> settings : Examples.settings().entrySet()) {
			String text = Files.readString(scripts.resolveSibling("settings/examples/" + settings.getKey() + ".yml"));
			assertEquals(settings.getValue(), text.replace("of examples/", "of ").strip());
		}
	}

	/** Steve tries the ones for players, and the console the others. If one of them fails, the last test finds it in the log. */
	@Test
	@Order(260)
	void commandsOfExamplesRun() throws IOException {
		loadRobot();
		server.run("robot Steve join");
		server.run("robot Alex join");
		server.run("op Steve");
		// One of them needs an island.
		server.run("fill 0 100 0 20 100 20 stone");
		server.run("saveisland");
		server.run("fill 0 100 0 20 100 20 air");
		List<String> problems = new ArrayList<>();
		for (String command : commandsInExamples("playerCommand")) {
			// These need websites, a proxy, LuckPerms and a restart.
			if (List.of("wisdom", "id <name>", "joke", "skin <name>", "deleteprofile", "suggest <idea...>", "hub", "rank", "moonlight", "dream")
					.contains(command)) continue;
			server.run("robot Steve use " + withArguments(command));
			for (String heard : loggedBy("Robot", server.run("robot Steve heard"))) if (WRONG.matcher(heard).find()) problems.add(command + ": " + heard);
		}
		for (String command : commandsInExamples("command")) {
			String said = String.join("\n", server.run(withArguments(command)));
			if (WRONG.matcher(said).find()) problems.add(command + ": " + said);
		}
		assertEquals(List.of(), problems);
		// It takes 5 seconds, and in that time the timers of the other examples run too.
		server.send("start");
		server.waitFor("Go!");
	}

	private static final Pattern WRONG = Pattern.compile("Unknown or incomplete command|<--\\[HERE]|Use /\\w+|Something went wrong|don't have permission");

	private static List<String> commandsInExamples(String kind) throws IOException {
		String examples = String.join("\n", Examples.all().values());
		List<String> commands = Pattern.compile("(?<![.\\w])" + kind + "\\(\"(\\w+(?: [^\"]+)?)\"(?:, \"([^\"]*)\")?").matcher(examples).results()
				.map(found -> found.group(2) == null ? found.group(1) : (found.group(1) + " " + found.group(2)).strip()).distinct().toList();
		assertTrue(commands.size() > 20, commands.toString());
		return commands;
	}

	/** Turns "/timer <time> <what...>" into something that works. */
	private static String withArguments(String command) {
		return Pattern.compile("[<\\[](?:[^<>\\[\\]]*:)?([^<>\\[\\]]*)[>\\]]").matcher(command).replaceAll(argument -> switch (argument.group(1)) {
			case "player", "players", "offlineplayer", "entity", "targets" -> "Alex";
			case "amount", "number" -> "2";
			case "decimal" -> "2.5";
			case "item" -> "minecraft:bread";
			case "world" -> "world";
			case "location" -> "~ ~ ~";
			case "vector" -> "0,1,0";
			case "time" -> "1s";
			case String type when type.contains("..") && !type.endsWith("...") -> type.substring(type.indexOf("..") + 2);
			case String type when type.contains("|") -> type.substring(0, type.indexOf('|'));
			default -> "text";
		});
	}

	@Test
	@Order(270)
	void mistakesInTheDocsGiveTheErrorsThere() throws IOException {
		List<Examples.Mistake> mistakes = Examples.mistakes();
		assertTrue(mistakes.size() > 5, mistakes.toString());
		for (Examples.Mistake mistake : mistakes) {
			script("Hello", mistake.code());
			server.send("script reload Hello");
			Matcher command = Pattern.compile("\\(/(\\w+)\\)").matcher(mistake.says().getFirst());
			if (command.find()) {
				server.waitFor("oaded Hello in ");
				// Steve is still there from the last test.
				server.send((mistake.code().contains("playerCommand(") ? "robot Steve use " : "") + command.group(1));
			}
			for (String line : mistake.says()) server.waitFor("[script.java] " + line);
		}
	}

	@Test
	@Order(280)
	void nothingUnexpectedWasLogged() throws InterruptedException, IOException {
		try (TestWebsite website = new TestWebsite()) {
			website.page("/api/webhooks/2/secret", _ -> {
				Thread.sleep(1000);
				return new TestWebsite.Answer(204, "");
			});
			load("Bye", """
					public class Bye extends Script {
						@Override
						public void load() {}

						@Override
						public void unload() {
							for (int i = 0; i < 2; i++) discord("%s", "offline " + i);
						}
					}
					""".formatted(website.address("/api/webhooks/2/secret")));
			assertEquals(0, server.stop());
			assertTrue(website.requests.getLast().text().contains("offline 1"), website.requests.toString());
		}
		List<String> problems = new ArrayList<>();
		List<String> scriptErrors = new ArrayList<>();
		for (String entry : entries(server.allLines())) {
			String start = "ERROR]: [script.java] ";
			if (entry.contains(start)) {
				String firstLine = after(start, entry).lines().findFirst().orElseThrow();
				if (!firstLine.startsWith(" ")) scriptErrors.add(firstLine);
			} else if (entry.contains("failed main thread check: entity add")) {
				// Paper's own word about the mistake with async in the docs.
				continue;
			} else if (entry.contains("Async Command Builder") && entry.contains("ConcurrentModificationException")) {
				// Paper makes the list of commands for a player on another thread, and sometimes the robots are faster. After a reload, everyone gets a new one.
				continue;
			} else if (entry.contains("ERROR]") || entry.contains("Exception")
					|| (entry.contains("WARN]") && entry.contains("script.java") && !EXPECTED_WARNING.matcher(entry).find())) {
				problems.add(entry);
			}
		}
		assertEquals(List.of(), problems);
		List<String> expected = new ArrayList<>(List.of(
				"Error in Tries.java line 9 (recipe): IllegalStateException: This recipe doesn't work: Only 1 SADDLE fits in one place.",
				"Talk.java line 4: ')' or ',' expected. The ( of command is still open.",
				"Error in Arenas.java line 36 (/e2earena): IllegalStateException: No blocks are saved as \"nothing\" yet. Do that first with"
						+ " area.save(\"nothing\").",
				"Error in Things.java line 39 (/e2esaved): IllegalArgumentException: Can't save a CraftInventoryPlayer in variable 'e2e'. Save"
						+ " numbers, text, true/false, lists, maps, records, enums, ids, players, times or Bukkit types like Location and ItemStack,"
						+ " or start the name with - to keep it in memory only.",
				"Error in Things.java line 58 (/e2esword): IllegalStateException: Air can't have variables. Look first if there is an item: if"
						+ " (!item.isEmpty()) ...",
				"Error in Waits.java line 56 (steps): ArithmeticException: / by zero",
				"Error in Online.java line 32 (fetch): WebException: 127.0.0.1 answers with error 404: there's nothing at this address.",
				"Error in shared/Bank.java line 5, called by Shop.java line 4 (/e2eshop): IllegalArgumentException: no loans",
				"shared/Bank.java line 7: cannot find symbol: variable amont. Did you mean amount?",
				"Error in /script run: IllegalArgumentException: 'dimond' isn't an item: Unknown item 'minecraft:dimond' at position 0: <--[HERE]",
				"Error in /script run: IllegalArgumentException: 'stick[damge=5]' isn't an item: Unknown item component 'minecraft:damge'"
						+ " at position 6: stick[<--[HERE]",
				"Error in Places.java line 11 (EntityDamageEvent): IllegalStateException: Worlds can't come and go in the middle of this event."
						+ " Do it right after it, with later(1, () -> ...).",
				"Error in /script run: IllegalArgumentException: 'my world' can't be the name of a world. Use letters, numbers, - and _.",
				"Error in /script run: IllegalArgumentException: The server itself needs the world world. Take another name.",
				"Error in /script run: IllegalArgumentException: There's no world called 'e2ewhere' now. Load it first, for example with"
						+ " emptyWorld(\"e2ewhere\").",
				"Error in /script run: IllegalArgumentException: A copy of 'e2elobby' needs another name.",
				"Error in /script run (async): IllegalStateException: Worlds can only come and go on the main thread. Go back to it with"
						+ " sync(() -> ...).",
				"Error in Planet.java line 5 (terrain): ArithmeticException: / by zero",
				"/script run: cannot find symbol: method brodcast(String). Did you mean broadcast?",
				"Error in /script run (later): NullPointerException: Cannot invoke \"org.bukkit.World.getName()\""
						+ " because the return value of \"RunCode.world(String)\" is null",
				"Error in Main.java line 6 (/e2efail): NumberFormatException: For input string: \"x\"",
				"Main.java line 15: cannot find symbol: method lgo(String). Did you mean log?",
				"Error in Main.java line 8 (load): ArithmeticException: / by zero",
				"Error in Half.java line 8 (load): NullPointerException: Cannot invoke \"org.bukkit.World.getSpawnLocation()\""
						+ " because the return value of \"Half.world(String)\" is null",
				"Error in Skies.java line 19 (load): IllegalStateException: The server needs a restart before it knows the biome 'e2emoon'."
						+ " After that, this works.",
				"Vars.java line 1: reached end of file while parsing",
				"Vars.java line 1: reached end of file while parsing"));
		for (Examples.Mistake mistake : Examples.mistakes()) {
			expected.addAll(mistake.says().stream().filter(line -> !line.startsWith(" ") && !line.startsWith("Tip for ")).toList());
		}
		assertEquals(expected, scriptErrors);
	}

	/** The tips are about Steve, who's there in these tests, and about the mistakes in the docs. The code that they mean has spaces in front of it. */
	private static final Pattern EXPECTED_WARNING = Pattern.compile("1 failed: Vars\\.|The shared code didn't reload|Can't get the library (no\\.such:thing:1|exp4j) \\("
			+ "|\\[script\\.java] (?:    |Tip for \\w+\\.java line \\d+: (?:.* is null when |== only looks |wait is for something else ))");

	/** Puts stack traces with the line they belong to. */
	private static List<String> entries(List<String> lines) {
		List<String> entries = new ArrayList<>();
		for (String line : lines) {
			if (line.startsWith("[") || entries.isEmpty()) entries.add(line);
			else entries.add(entries.removeLast() + "\n" + line);
		}
		return entries;
	}

	private static void loadRobot() throws IOException {
		load("Robot", Files.readString(Path.of("src/test/resources/Robot.java")));
	}

	private static void script(String name, String text) throws IOException {
		Files.writeString(scripts.resolve(name + ".java"), text);
	}

	private static void load(String name, String text) throws IOException {
		script(name, text);
		server.send("script reload " + name);
		server.waitFor("oaded " + name + " in ");
	}

	/** What a script wrote with log(). */
	private static List<String> loggedBy(String script, List<String> lines) {
		String start = "[script.java] [" + script + "] ";
		return new ArrayList<>(lines.stream().filter(line -> line.contains(start)).map(line -> after(start, line)).toList());
	}

	private static String after(String start, String line) {
		return line.substring(line.indexOf(start) + start.length());
	}

	private static void assertHas(List<String> lines, String text) {
		assertTrue(lines.stream().anyMatch(line -> line.contains(text)), () -> "No \"" + text + "\" in:\n" + String.join("\n", lines));
	}

	private static void assertUnknown(String command) {
		assertHas(server.run(command), "Unknown or incomplete command");
	}
}
