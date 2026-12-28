package dev.scriptjava.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.Script;
import dev.scriptjava.TestClasspath;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/** What script.java adds to the errors of the compiler. */
class ErrorHintsTest {
	private static final ScriptCompiler COMPILER = new ScriptCompiler(TestClasspath.paths());

	@AfterAll
	static void close() {
		COMPILER.close();
	}

	@Test
	void codeGoesInsideOfTheBrackets() {
		assertHint("The code goes inside of the brackets: on(EntityDamageEvent.class, event -> { ... });", """
				on(EntityDamageEvent.class)
				{
					if (event.getCause() == EntityDamageEvent.DamageCause.VOID) {
						event.setCancelled(true);
					}
				}""");
		assertHint("The code goes inside of the brackets: on(PlayerJoinEvent.class, event -> { ... });", "on(PlayerJoinEvent) {\n\tlog(1);\n}");
		assertHint("The code goes inside of the brackets: on(PlayerJoinEvent.class, event -> { ... });", "on(PlayerJoinEvent.class, event) {\n\tlog(1);\n});");
		assertHint("The code goes inside of the brackets: on(PlayerJoinEvent.class, event -> { ... });", "on(PlayerJoinEvent.class, event) -> {\n\tlog(1);\n});");
		assertHint("The code goes inside of the brackets: on(PlayerJoinEvent.class, event -> { ... });", "on(PlayerJoinEvent.class, event) -> log(1));");
		assertHint("The code goes inside of the brackets: command(\"a\", (sender, args) -> { ... });", "command(\"a\", (sender, args)) -> {\n\tlog(1);\n});");
		assertHint("The code goes inside of the brackets: later(20, () -> { ... });", "later(20) -> {\n\tlog(1);\n});");
		assertHint("The code goes inside of the brackets: every(seconds(1), () -> { ... });", "every(seconds(1)) {\n\tlog(1);\n}");
		assertHint("The code goes inside of the brackets: async(() -> { ... });", "async() {\n\tlog(1);\n}");
		assertHint("The code goes inside of the brackets: command(\"a)\", (sender, args) -> { ... });", "command(\"a)\") {\n\tlog(1);\n}");
		assertHint("The code goes inside of the brackets: playerCommand(\"a\", \"<b>\", (player, args) -> { ... });", "playerCommand(\"a\", \"<b>\", (player, args)) {\n\tlog(1);\n}");
		assertHint("The code goes inside of the brackets: button(3, Material.BREAD, \"Bread\", player -> { ... });", "menu(\"a\", 3).button(3, Material.BREAD, \"Bread\") {\n\tlog(1);\n}");
	}

	@Test
	void arrows() {
		assertHint("There's an arrow missing: event -> {", "on(PlayerJoinEvent.class, event {\n\tlog(1);\n});");
		assertHint("There's an arrow missing: (sender, args) -> {", "command(\"a\", (sender, args) {\n\tlog(1);\n});");
		assertHint("The arrow is written -> in Java.", "on(PlayerJoinEvent.class, event => {\n\tlog(1);\n});");
		assertHint("There's something missing before the {: later(5, () -> { ... });", "later(5, {\n\tlog(1);\n});");
	}

	@Test
	void bracketsThatArentClosed() {
		assertHint("The ( of on in line 4 is still open, so write }); here.", "on(PlayerJoinEvent.class, event -> {\n\tlog(1);\n}");
		assertHint("The ( of on in line 4 is still open, so write }); here.", "on(PlayerJoinEvent.class, event -> {\n\tlog(1);\n};");
		assertHint("The ( of command is still open.", "command(\"a\", (sender, args) -> log(1);");
		assertHint("The ( of log in line 4 is still open.", "log(\"a\"\n\t+ 1;");
		assertHint("The { in line 5 is never closed.", "on(PlayerJoinEvent.class, event -> {\n\tif (true) {\n\t\tlog(1);\n});");
		assertHint("The } in line 8 is one too many.", "on(PlayerJoinEvent.class, event -> {\n\tif (true) {\n\t\tlog(1);\n\t}\n\t}\n});");
		assertHint("The } in line 6 is one too many.", "if (true) {\n\tlog(1);\n\t}\n}");
		assertEquals("The { in line 3 is never closed.",
				hints("public class Hello extends Script {\n\t@Override\n\tpublic void load() {\n\t\tlog(1);\n\n\tprivate void helper() {\n\t\tlog(2);\n\t}\n}\n").getFirst());
		assertEquals("The { in line 1 is never closed.", hints("public class Hello extends Script {\n\tpublic void load() {\n\t\tlog(1);\n\t}\n").getFirst());
		// Nobody can say which one it is when nothing is moved to the right.
		assertEquals("A } is missing somewhere.", hints("public class Hello extends Script {\npublic void load() {\nif (true) {\nlog(1);\n}\n}\n").getFirst());
	}

	@Test
	void whatIsInTextsAndCommentsDoesntCount() {
		assertHint("The ( of on in line 6 is still open, so write }); here.", "log(\"{ ( \\\" {\"); // it's {\n/* ( {\n */ on(PlayerJoinEvent.class, event -> {\n\tlog('{');\n}");
		assertHint("The ( of later in line 7 is still open, so write }); here.", "log(\"\"\"\n\t{ \"( {\n\t\"\"\");\nlater(5, () -> {\n\tlog(1);\n}");
	}

	@Test
	void texts() {
		assertHint("Text goes in double quotes: \"hello\"", "log('hello');");
		assertHint("The \" at the end of the text is missing.", "log(\"hello);");
		assertHint("Quotes in code are straight: \"", "log(“hello”);");
		assertHint("Java needs brackets: broadcast(\"hello\");", "broadcast \"hello\"");
	}

	@Test
	void methodsInMethods() {
		assertHint("A method can't be inside of another one. Put it below that one.", "log(1);\nprivate void helper(Player player) {\n\tlog(1);\n}");
		assertHint("A method can't be inside of another one. Put it below that one.", "log(1);\nString helper() {\n\treturn \"a\";\n}");
	}

	@Test
	void onlyTheFirstOneOfThoseCounts() {
		assertEquals(1, compile("on(PlayerJoinEvent.class, event => {\n\tlog(1);\n});").size());
		assertEquals(1, compile("log('hello');").size());
		// These are both wrong.
		assertEquals(2, compile("lgo(1);\nsned(2);").size());
	}

	@Test
	void didYouMean() {
		assertHint("Did you mean broadcast?", "brodcast(\"hi\");");
		assertHint("Did you mean send?", "on(PlayerJoinEvent.class, event -> sned(event.getPlayer(), \"hi\"));");
		assertHint("Did you mean sendMessage?", "on(PlayerJoinEvent.class, event -> event.getPlayer().sendMesage(\"hi\"));");
		assertHint("Did you mean getPlayer?", "on(PlayerJoinEvent.class, event -> log(event.getplayer()));");
		assertHint("Did you mean DIAMOND_SWORD?", "log(Material.DIAMND_SWORD);");
		assertHint("Did you mean PlayerJoinEvent?", "on(PlayerJionEvent.class, event -> log(1));");
		assertHint("Did you mean Material?", "log(Materail.STONE);");
		assertHint("Did you mean coins?", "int coins = 5;\nlog(cions);");
		assertHint("Did you mean other?", "players().forEach(other -> log(othr));");
		assertHint("Did you mean ENTITY_PLAYER_LEVELUP?", "log(Sound.LEVEL_UP);");
		assertHint("", "log(somethingElse);");
		assertHint("", "log(Material.QWERTZUIOP);");
	}

	@Test
	void namesFromOldVersions() {
		assertHint("It's called SHARPNESS now.", "log(Enchantment.DAMAGE_ALL);");
		assertHint("It's called MAX_HEALTH now.", "log(Attribute.GENERIC_MAX_HEALTH);");
		assertHint("It's called DUST now.", "log(Particle.REDSTONE);");
	}

	@Test
	void theNewNamesAreThere() throws ReflectiveOperationException {
		Map<String, String> folders = Map.of("Enchantment", "org.bukkit.enchantments.", "PotionEffectType", "org.bukkit.potion.", "PotionType", "org.bukkit.potion.",
				"Particle", "org.bukkit.", "EntityType", "org.bukkit.entity.", "Attribute", "org.bukkit.attribute.", "Material", "org.bukkit.", "ItemFlag", "org.bukkit.inventory.");
		List<String> wrong = new ArrayList<>();
		for (Map.Entry<String, String> name : OldNames.NEW.entrySet()) {
			String[] old = name.getKey().split("\\.");
			// The class itself needs a server, but its names don't.
			List<String> fields = Arrays.stream(Class.forName(folders.get(old[0]) + old[0], false, getClass().getClassLoader()).getFields()).map(field -> field.getName()).toList();
			if (fields.contains(old[1])) wrong.add(name.getKey() + " is still there");
			if (!fields.contains(name.getValue())) wrong.add(old[0] + "." + name.getValue() + " isn't there");
		}
		assertEquals(List.of(), wrong.stream().sorted().toList());
	}

	@Test
	void namesWithAndWithoutBrackets() {
		assertHint("It's a method, so it needs brackets: getName()", "on(PlayerJoinEvent.class, event -> log(event.getPlayer().getName));");
		assertHint("It's a method, so it needs brackets: players()", "log(players.size());");
		assertHint("It has no brackets: vars", "log(vars().get(\"a\"));");
		assertHint("For an array it's .length, without brackets.", "command(\"a\", (sender, args) -> log(args.length()));");
		assertHint("Here it's size().", "log(players().length);");
		assertHint("Here it's size().", "log(players().length());");
		assertHint("Here it's length().", "log(\"a\".size());");
	}

	@Test
	void thePlayerOfAnEvent() {
		assertHint("Write this above it: Player player = event.getPlayer();", "on(PlayerJoinEvent.class, event -> {\n\tsend(player, \"hi\");\n});");
		assertHint("Write this above it: Player player = e.getPlayer();", "on(PlayerJoinEvent.class, EventPriority.HIGH, e -> {\n\tif (true) {\n\t\tplayer.kick();\n\t}\n});");
		assertHint("Write this around it: if (event.getEntity() instanceof Player player) { ... }", "on(EntityDamageEvent.class, event -> player.kick());");
		assertHint("Here it's called e.", "on(PlayerJoinEvent.class, e -> log(event.getPlayer()));");
		assertHint("In a command it's the sender. With playerCommand(..., (player, args) -> ...) it's always a player.", "command(\"a\", (sender, args) -> send(player, \"hi\"));");
		assertHint("In a playerCommand it's called player.", "playerCommand(\"a\", (player, args) -> send(sender, \"hi\"));");
	}

	@Test
	void notEveryoneIsAPlayer() {
		assertHint("Use playerCommand(...) instead of command(...), then it's always a player.", "command(\"a\", (sender, args) -> sender.getInventory().clear());");
		assertHint("Use playerCommand(...) instead of command(...), then it's always a player.", "command(\"a\", (sender, args) -> {\n\tPlayer player = sender;\n});");
		assertHint("Not every Entity is a Player. Check it first: if (event.getEntity() instanceof Player player) { ... }", "on(EntityDamageEvent.class, event -> event.getEntity().setFoodLevel(5));");
		assertHint("Not every Entity is a Player. Check it first: if (event.getEntity() instanceof Player player) { ... }", "on(EntityDamageEvent.class, event -> {\n\tPlayer player = event.getEntity();\n});");
		assertHint("Not every Entity is a LivingEntity. Check it first: if (event.getEntity() instanceof LivingEntity living) { ... }", "on(EntityDamageEvent.class, event -> event.getEntity().setHealth(5));");
		assertHint("getPlayer() gives the player, or null when they aren't online.", "command(\"a\", \"<b:offlineplayer>\", (sender, args) -> {\n\tPlayer other = args.offlinePlayer(\"b\");\n});");
	}

	@Test
	void imports() {
		assertHint("It needs a line at the top of the file: import java.nio.file.Files;", "log(Files.exists(null));");
		assertHint("It needs a line at the top of the file: import java.util.regex.Pattern; or import org.bukkit.block.banner.Pattern;", "Pattern pattern = null;");
		assertHint("It needs a line at the top of the file: import net.kyori.adventure.text.event.ClickEvent;", "log(ClickEvent.openUrl(\"https://example.com\"));");
	}

	@Test
	void types() {
		assertHint("Put text(...) around it.", "on(PlayerJoinEvent.class, event -> event.joinMessage(\"hi\"));");
		assertHint("Put ItemStack.of(...) around it.", "players().getFirst().give(Material.STONE);");
		assertHint("Put ItemStack.of(...) around it.", "ItemStack stone = Material.STONE;");
		assertHint("Put .getType() behind the Block.", "on(BlockBreakEvent.class, event -> {\n\tif (event.getBlock() == Material.STONE) log(1);\n});");
		assertHint("Put \"\" + in front of it.", "broadcast(5);");
		assertHint("Integer.parseInt(...) makes a number out of text.", "int number = \"5\";");
		assertHint("Put List.copyOf(...) around it.", "List<Player> all = Bukkit.getOnlinePlayers();");
		assertHint("One = sets it. To compare text, write a.equals(b).", "command(\"a\", (sender, args) -> {\n\tif (args[0] = \"b\") log(1);\n});");
		assertHint("One = sets it. To compare, write ==.", "int a = 5;\nif (a = 6) log(1);");
		assertHint("Player is only the type. Use a variable, like player.", "log(Player.getName());");
	}

	@Test
	void numbers() {
		assertHint("Use long instead of int, or put (int) in front of it.", "int time = seconds(5);");
		assertHint("(int) (...) around it cuts off what's behind the point.", "int half = 5 * 0.5;");
		assertHint("Put an f behind the number, like 0.5f, or (float) in front of it.", "players().getFirst().setWalkSpeed(0.5);");
	}

	@Test
	void methodsWithOtherArguments() {
		assertHint("It's used like this: on(PlayerJoinEvent.class, event -> { ... });", "on(PlayerJoinEvent.class);");
		assertHint("It's used like this: on(PlayerJoinEvent.class, event -> { ... });", "on(PlayerJoinEvent.class, () -> log(1));");
		assertHint("There's title(Audience, String, String).", "title(players().getFirst(), \"a\");");
		assertHint("There's teleport(Location) and teleport(Entity).", "players().getFirst().teleport(\"spawn\");");
	}

	@Test
	void otherErrors() {
		assertHint("Make it a field of the class, or use vars.", "int uses = 0;\nlater(5, () -> uses++);");
		assertHint("Take another name for this one.", "int a = 1;\nint a = 2;");
		assertHint("Give it something from the start, like 0 or null.", "int a;\nlog(a);");
		assertHint("Write throws Exception behind the brackets of the method.", "java.nio.file.Files.delete(null);");
		assertHint("Use a normal for loop here, or put try { ... } catch (Exception e) { ... } around it.", "players().forEach(player -> java.nio.file.Files.delete(null));");
		assertEquals(List.of("A script needs public void load() { ... }"), hints("public class Hello extends Script {}"));
		assertEquals(List.of("Write public in front of it."), hints("public class Hello extends Script {\n\t@Override\n\tvoid load() {}\n}"));
		assertEquals(List.of("In scripts it's load()."), hints("public class Hello extends Script {\n\tpublic void load() {}\n\n\t@Override\n\tpublic void onEnable() {}\n}"));
	}

	@Test
	void everyKindOfCodeIsKnown() {
		var missing = new TreeSet<String>();
		for (Method method : Script.class.getMethods()) {
			Class<?>[] types = method.getParameterTypes();
			Class<?> last = types.length == 0 ? void.class : types[types.length - 1];
			if (last.isInterface() && last.getPackage() == Script.class.getPackage() && !ScriptMethods.CODE.containsKey(last.getSimpleName())) missing.add(last.getSimpleName());
		}
		assertEquals(new TreeSet<>(), missing);
	}

	@Test
	void distance() {
		assertEquals(0, NameHints.distance("getplayer", "getPlayer"));
		assertEquals(1, NameHints.distance("sned", "send"));
		assertEquals(1, NameHints.distance("Materal", "Material"));
		assertEquals(1, NameHints.distance("Materiel", "Material"));
		assertEquals(2, NameHints.distance("Nope", "Note"));
		assertEquals(3, NameHints.distance("", "xyz"));
	}

	private static void assertHint(String expected, String inLoad) {
		assertEquals(expected, hints(script(inLoad)).getFirst(), inLoad);
	}

	private static List<CompileError> compile(String inLoad) {
		return errors(script(inLoad));
	}

	private static String script(String inLoad) {
		return "public class Hello extends Script {\n\t@Override\n\tpublic void load() {\n\t\t" + inLoad.replace("\n", "\n\t\t") + "\n\t}\n}\n";
	}

	private static List<String> hints(String script) {
		return errors(script).stream().map(CompileError::hint).toList();
	}

	private static List<CompileError> errors(String script) {
		CompileResult result = COMPILER.compile(Map.of("Hello", script), Map.of());
		assertFalse(result.ok(), script);
		assertTrue(result.errors().getFirst().line() > 0, script);
		return result.errors();
	}
}
