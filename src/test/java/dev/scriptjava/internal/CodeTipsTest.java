package dev.scriptjava.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.TestClasspath;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/** What script.java says about code that Java takes, but that does something else than it looks like. */
class CodeTipsTest {
	private static final ScriptCompiler COMPILER = new ScriptCompiler(TestClasspath.paths());

	@AfterAll
	static void close() {
		COMPILER.close();
	}

	@Test
	void tagsInMethodsThatDontKnowThem() {
		String join = "on(PlayerJoinEvent.class, event -> {\n\tPlayer player = event.getPlayer();\n\t%s\n});";
		assertTip("<green> only works in methods of script.java. Use send(player, \"<green>Hi\").", join.formatted("player.sendMessage(\"<green>Hi\");"));
		assertTip("<green> only works in methods of script.java. Use tabList(player, \"<green>Hi\", \"...\").", join.formatted("player.setPlayerListHeader(\"<green>Hi\");"));
		assertTip("<#4DCDA4> only works in methods of script.java. Use tabList(player, \"<#4DCDA4>a\", \"b\").",
				join.formatted("player.setPlayerListHeaderFooter(\"<#4DCDA4>a\", \"b\");"));
		assertTip("<gold> only works in methods of script.java. Use title(player, \"<gold>Hi\", \"there\").", join.formatted("player.sendTitle(\"<gold>Hi\", \"there\", 10, 70, 20);"));
		assertTip("<red> only works in methods of script.java. Use player.kick(text(\"<red>Out\")).", join.formatted("player.kickPlayer(\"<red>Out\");"));
		assertTip("<red> only works in methods of script.java. Use player.playerListName(text(\"<red>\" + player.getName())).",
				join.formatted("player.setPlayerListName(\"<red>\" + player.getName());"));
		assertTip("<yellow> only works in methods of script.java. Use event.joinMessage(text(\"<yellow>Hi\")).", join.formatted("event.setJoinMessage(\"<yellow>Hi\");"));
		assertTip("<green> only works in methods of script.java. Use text(\"<green>Hi\").", join.formatted("player.sendMessage(Component.text(\"<green>Hi\"));"));
		assertTip("<red> only works in methods of script.java. Use menu(\"<red>Shop\", rows).", "Bukkit.createInventory(null, 27, \"<red>Shop\");");
		assertTip("<red> only works in methods of script.java. Use meta.displayName(text(\"<red>Sword\")).", "ItemStack.of(Material.STONE).editMeta(meta -> meta.setDisplayName(\"<red>Sword\"));");
		assertTip("<gray> only works in methods of script.java. Use meta.lore(List.of(text(\"...\"))).", "ItemStack.of(Material.STONE).editMeta(meta -> meta.setLore(List.of(\"<gray>Old\")));");
		assertTip("<red> only works in methods of script.java. Use event.line(0, text(\"<red>Hi\")).", "on(SignChangeEvent.class, event -> event.setLine(0, \"<red>Hi\"));");
	}

	@Test
	void codesForColors() {
		assertTip("Codes like &a don't work here. Write <green>.", "broadcast(\"&aHi\");");
		assertNone("broadcast(\"Oh §cno\");");
		assertTip("Codes like &7 don't work here. Write <gray>.", "item(Material.STONE, \"Stone\", \"&7Old\");");
		assertTip("Codes like &6 don't work here. Write <gold>.", "menu(\"&6Shop\", 3);");
		assertTip("Codes like &c don't work here. Use broadcast(\"<red><bold>Server\").", "Bukkit.broadcastMessage(\"&c&lServer\");");
		assertTip("Codes like &7 don't work here. Write <gray>.", "chatFormat((player, message) -> \"&7\" + player.getName() + \": \" + message);");
		assertTip("Codes like &c don't work here. Write <red>.", "placeholder(\"rank\", player -> {\n\tif (player.isOp()) return \"&cAdmin\";\n\treturn \"\";\n});");
		assertTip("Codes like &a don't work here. Write <green>.", "broadcast(smallCaps(\"&aHi\"));");
		// The old methods do know these.
		assertNone("Bukkit.broadcastMessage(\"§cServer\");");
		assertNone("broadcast(\"Q&A, this & that, https://example.com/?a=1&b=2\");");
		// Other plugins have their own.
		assertNone("console(\"lp group admin meta setprefix &c[Admin]\");");
		assertNone("Bukkit.broadcastMessage(org.bukkit.ChatColor.translateAlternateColorCodes('&', \"&aHi\"));");
	}

	@Test
	void tagsWhereTheyWork() {
		assertNone("broadcast(\"<green>Hi\");", "Bukkit.broadcast(text(\"<green>Hi\"));", "Bukkit.broadcastMessage(\"Hi <name>\");");
		assertNone("on(PlayerJoinEvent.class, event -> event.getPlayer().sendRichMessage(\"<green>Hi\"));");
	}

	@Test
	void objectsInTexts() {
		String join = "on(PlayerJoinEvent.class, event -> %s);";
		assertTip("This gives something like CraftPlayer{name=Steve}. Put .getName() behind event.getPlayer().", join.formatted("broadcast(\"Hi \" + event.getPlayer())"));
		assertTip("This gives something like CraftPlayer{name=Steve}. Put .getName() behind event.getPlayer().", join.formatted("vars.set(\"coins.\" + event.getPlayer(), 5)"));
		assertTip("This gives something like CraftPlayer{name=Steve}. Put .getName() behind event.getPlayer().", join.formatted("broadcast(\"Hi %s\".formatted(event.getPlayer()))"));
		assertTip("This gives something like CraftWorld{name=world}. Put .getName() behind it.",
				join.formatted("broadcast(\"In \" + event.getPlayer().getLocation().toCenterLocation().getWorld())"));
		assertTip("This gives something like TextComponentImpl{content=...}. Put plain(...) around event.joinMessage().", join.formatted("broadcast(\"\" + event.joinMessage())"));
		// There it helps to see all of it.
		assertNone(join.formatted("log(\"player \" + event.getPlayer())"));
		assertNone(join.formatted("broadcast(event.getPlayer().getName() + \" at \" + event.getPlayer().getX() + Material.STONE)"));
	}

	@Test
	void theSameObject() {
		String command = "command(\"a\", (sender, args) -> {\n\tif (%s) log(1);\n});";
		assertTip("== only looks if it's the same object, and not what's in it. Use args[0].equals(\"on\").", command.formatted("args[0] == \"on\""));
		assertTip("!= only looks if it's the same object, and not what's in it. Use !sender.getName().equals(\"Steve\").", command.formatted("sender.getName() != \"Steve\""));
		assertTip("== only looks if it's the same object, and not what's in it. Use (\"a\" + args[0]).equals(args[1]).", command.formatted("\"a\" + args[0] == args[1]"));
		assertTip("== only looks if it's the same object, and not what's in it. Use a.equals(b).", "Integer a = 500, b = 500;\nif (a == b) log(1);");
		assertTip("== only looks if it's the same object, and not what's in it. Use world(\"a\").getChunkAt(0, 0).equals(world(\"b\").getChunkAt(0, 0)).",
				"if (world(\"a\").getChunkAt(0, 0) == world(\"b\").getChunkAt(0, 0)) log(1);");
		assertEquals("\t\tif (name() ".length() + 1, tips(script("if (name() == \"a\") log(1);")).getFirst().column());
		assertNone(command.formatted("args[0] == null || sender == player(\"Steve\") || world(\"a\").getEnvironment() == World.Environment.NORMAL"));
		assertNone("Integer a = 500;\nif (a == 500) log(1);");
	}

	@Test
	void neverEqual() {
		String join = "on(PlayerJoinEvent.class, event -> {\n\tPlayer player = event.getPlayer();\n\tif (%s) log(1);\n});";
		assertTip("This is never true: one is a Material, and the other one a String. Write Material.STONE, or Material.matchMaterial(...) for a name.",
				join.formatted("player.getInventory().getItemInMainHand().getType().equals(\"STONE\")"));
		assertTip("This is never true: one is a Player, and the other one a String. Put .getName() behind player.", join.formatted("player.equals(\"Steve\")"));
		assertTip("This is never true: one is a String, and the other one a World. Put .getName() behind player.getWorld().", join.formatted("\"world\".equals(player.getWorld())"));
		assertTip("This is never true: one is a UUID, and the other one a Player. Put .getUniqueId() behind player.", join.formatted("player.getUniqueId().equals(player)"));
		assertTip("This is never true: one is a Component, and the other one a String. plain(...) makes normal text out of event.joinMessage().", join.formatted("Objects.equals(event.joinMessage(), \"hi\")"));
		assertNone(join.formatted("player.equals(player(\"Steve\")) && player.getName().equals(\"Steve\") && Objects.equals(player.getName(), null)"));
	}

	@Test
	void neverInThere() {
		String fields = "Set<UUID> ids = new HashSet<>();\nMap<UUID, Integer> coins = new HashMap<>();\nList<String> names = new ArrayList<>();\nPlayer player = players().getFirst();\n";
		assertTip("This never finds anything: ids is for UUID, and this is a Player. Put .getUniqueId() behind player.", fields + "if (ids.contains(player)) log(1);");
		assertTip("This never finds anything: coins is for UUID, and this is a Player. Put .getUniqueId() behind player.", fields + "log(coins.getOrDefault(player, 0));");
		assertTip("This never finds anything: coins is for UUID, and this is a String. UUID.fromString(...) makes an id out of text.", fields + "coins.remove(\"Steve\");");
		assertTip("This never finds anything: names is for String, and this is a Player. Put .getName() behind player.", fields + "names.remove(player);");
		assertNone(fields + "if (ids.contains(player.getUniqueId()) || names.contains(player.getName()) || coins.containsKey(player.getUniqueId())) names.remove(0);");
		assertNone("List<Object> things = new ArrayList<>();\nlog(things.contains(\"a\"));", "List things = new ArrayList();\nlog(things.contains(\"a\"));");
		assertNone("Map<String, List<? extends Entity>> found = new HashMap<>();\nlog(found.get(\"a\").contains(players().getFirst()));");
	}

	@Test
	void resultsThatNothingUses() {
		assertTip("This gives a new text, and the old one stays the same. Write name = name.replace(...);", "String name = \"a\";\nname.replace(\"a\", \"b\");");
		assertTip("This gives a new text, and the old one stays the same. Nothing uses the new one.", "name().toUpperCase();");
		assertTip("This gives a new text, and the old one stays the same. Write line = line.append(...);", "Component line = text(\"a\");\nline.append(text(\"b\"));");
		assertNone("String name = \"a\";\nname = name.replace(\"a\", \"b\");", "StringBuilder text = new StringBuilder();\ntext.append(\"a\");");
		assertNone("var text = Component.text();\ntext.append(text(\"b\"));\nlog(text.build());");
	}

	@Test
	void wholeNumbers() {
		String start = "int kills = 5;\nint deaths = 3;\n";
		String both = "Both are whole numbers, so the result is one too: 1 / 2 is 0. Write ";
		assertTip(both + "(double) kills / deaths.", start + "double ratio = kills / deaths;");
		assertTip(both + "(double) kills / deaths.", start + "bossBar(players().getFirst(), \"a\", kills / deaths);");
		assertTip(both + "(double) kills / deaths.", start + "if (kills / deaths > 1.5) log(1);");
		assertTip(both + "kills * 100 / deaths.", start + "int percent = kills / deaths * 100;");
		assertTip(both + "(kills + deaths) / 2.0.", start + "double average = (kills + deaths) / 2;");
		assertTip(both + "1 / 2.0.", "sound(players().getFirst(), Sound.ENTITY_CAT_PURR, 1, 1 / 2);");
		assertTip(both + "amount / 2.0.", tips("public class Hello extends Script {\n\tpublic void load() {}\n\tdouble half(int amount) {\n\t\treturn amount / 2;\n\t}\n}"));
		assertNone(start + "int half = kills / 2;\ndouble even = 20 / 2;\ndouble right = (double) kills / deaths;\ndouble chunk = kills / 16 * 16;\nlater(kills / 2, () -> {});");
	}

	@Test
	void otherNumbers() {
		assertTip("This is always 0, because Math.random() is less than 1. Use random(1, 6).", "int dice = (int) Math.random() * 6;");
		assertNone("int dice = (int) (Math.random() * 6);");
		assertTip("This is too big for an int, so it's -1702967296. Write 1000L at the start.", "long month = 1000 * 60 * 60 * 24 * 30;");
		assertNone("long month = 1000L * 60 * 60 * 24 * 30;", "long day = 1000 * 60 * 60 * 24;");
	}

	@Test
	void codeThatRunsAnyway() {
		assertTip("This ; ends the if, so the code below it always runs. Take it away.", "int a = 5;\nif (a > 6);\n{\n\tlog(1);\n}");
		assertTip("This ; ends the loop, so the code below it only runs once. Take it away.", "for (int i = 0; i < 5; i++);\nlog(1);");
		assertTip("There's no break; after this, so the code of the next case runs too.", "switch (players().size()) {\n\tcase 0:\n\t\tlog(0);\n\tcase 1:\n\t\tlog(1);\n}");
		assertNone("switch (players().size()) {\n\tcase 0:\n\t\tif (true) return; else break;\n\tcase 1, 2:\n\tcase 3:\n\t\tlog(1);\n}");
		assertNone("switch (players().size()) {\n\tcase 0 -> log(0);\n\tdefault -> log(1);\n}", "if (true) log(1);\nelse log(2);");
	}

	@Test
	void waiting() {
		assertTip("The whole server stops for that long. Use later(20, () -> { ... }), or pause(20) in steps(() -> { ... }).", "command(\"a\", (sender, args) -> Thread.sleep(1000));");
		assertTip("The whole server stops for that long. Use pause(10).", "command(\"a\", (sender, args) -> steps(() -> Thread.sleep(500)));");
		assertTip("wait is for something else in Java. Use pause(20).", "steps(() -> wait(20));");
		assertTip("wait is for something else in Java. Use later(ticks, () -> { ... }), or pause(ticks) in steps(() -> { ... }).", "command(\"a\", (sender, args) -> wait(seconds(1)));");
		assertNone("async(() -> Thread.sleep(1000));", "command(\"a\", (sender, args) -> async(() -> Thread.sleep(1000)));");
		assertNone("on(org.bukkit.event.player.AsyncPlayerPreLoginEvent.class, event -> Thread.sleep(1000));", "new Thread(() -> {\n\ttry {\n\t\tThread.sleep(5);\n\t} catch (InterruptedException e) {}\n}).start();");
	}

	@Test
	void moreAndMore() {
		assertTip("This adds one more each time the code runs, and all of them stay. Put on(...) directly in load().",
				"on(PlayerJoinEvent.class, event -> {\n\ton(PlayerMoveEvent.class, move -> {});\n});");
		assertTip("This adds one more each time the code runs, and all of them stay. Put command(...) directly in load().",
				"command(\"a\", (sender, args) -> later(5, () -> command(\"b\", (other, words) -> {})));");
		assertTip("This starts one more timer each time, and none of them stops. Put it directly in load(), or stop it with timer -> { ... timer.cancel(); }.",
				"on(PlayerJoinEvent.class, event -> every(20, () -> {}));");
		assertNone("later(5, () -> on(PlayerJoinEvent.class, event -> {}));", "for (String name : List.of(\"a\", \"b\")) command(name, (sender, args) -> {});");
		assertNone("on(PlayerJoinEvent.class, event -> {\n\tevery(20, timer -> timer.cancel());\n\tTask task = every(20, () -> {});\n\tlater(5, task::cancel);\n});");
	}

	@Test
	void afterTheEvent() {
		assertTip("The event is over by then, so this does nothing. Do it before later(...).", "on(BlockBreakEvent.class, event -> later(1, () -> event.setCancelled(true)));");
		assertTip("The event is over by then, so this does nothing. Do it before async(...).", "on(BlockBreakEvent.class, event -> async(() -> {\n\tif (true) event.setDropItems(false);\n}));");
		assertNone("on(BlockBreakEvent.class, event -> {\n\tevent.setCancelled(true);\n\tlater(1, () -> event.getPlayer().setHealth(5));\n});");
	}

	@Test
	void copies() {
		String start = "Player player = players().getFirst();\nItemStack item = player.getInventory().getItemInMainHand();\nBlock block = player.getLocation().getBlock();\n";
		String copy = "This changes a copy, and nothing else. ";
		assertTip(copy + "Use player.teleport(player.getLocation().add(0, 5, 0));", start + "player.getLocation().add(0, 5, 0);");
		assertTip(copy + "Put it in a variable, change that one, and use player.teleport(...);", start + "player.getLocation().setYaw(90);");
		assertTip(copy + "Use player.setVelocity(player.getVelocity().setY(1));", start + "player.getVelocity().setY(1);");
		assertTip(copy + "Use item.editMeta(meta -> meta.setUnbreakable(true));", start + "item.getItemMeta().setUnbreakable(true);");
		assertTip(copy + "Put it in a variable, change that one, and use .update() on it.", start + "((Sign) block.getState()).setWaxed(true);");
		assertNone(start + "player.teleport(player.getLocation().add(0, 5, 0));\nplayer.getLocation().getBlock().setType(Material.STONE);\nitem.setAmount(5);");
	}

	@Test
	void copiesInVariables() {
		String start = "Player player = players().getFirst();\nItemStack item = player.getInventory().getItemInMainHand();\nBlock block = player.getLocation().getBlock();\n";
		String copy = "This changes a copy, and nothing else. Write ";
		assertTip(copy + "item.setItemMeta(meta); after it.", start + "ItemMeta meta = item.getItemMeta();\nif (meta.hasLore()) return;\nmeta.setUnbreakable(true);");
		assertTip(copy + "sign.update(); after it.", start + "if (block.getState() instanceof Sign sign) sign.getSide(org.bukkit.block.sign.Side.FRONT).line(0, text(\"a\"));");
		assertTip(copy + "player.teleport(place); after it.", start + "Location place = player.getLocation();\nplace.setYaw(90);");
		assertTip(copy + "player.setVelocity(speed); after it.", start + "Vector speed = player.getVelocity();\nspeed.setY(1);");
		assertNone(start + "ItemMeta meta = item.getItemMeta();\nmeta.setUnbreakable(true);\nitem.setItemMeta(meta);");
		assertNone(start + "Sign sign = (Sign) block.getState();\nsign.setWaxed(true);\nsign.update();", start + "Chest chest = (Chest) block.getState();\nchest.getInventory().addItem(item);");
		assertNone(start + "Location place = player.getLocation();\nplace.add(0, 5, 0);\nplace.getBlock().setType(Material.STONE);");
	}

	@Test
	void listsInLoops() {
		String start = "List<String> names = new ArrayList<>();\nMap<String, Integer> coins = new HashMap<>();\n";
		assertTip("This fails, because the loop still goes through names. Let it go through List.copyOf(names).", start + "for (String name : names) if (name.isEmpty()) names.remove(name);");
		assertTip("This fails, because the loop still goes through coins. Let it go through List.copyOf(coins.keySet()).", start + "for (String name : coins.keySet()) {\n\tcoins.remove(name);\n}");
		assertNone(start + "for (String name : names) {\n\tif (name.isEmpty()) {\n\t\tnames.remove(name);\n\t\tbreak;\n\t}\n}", start + "for (String name : List.copyOf(names)) names.remove(name);");
		assertNone(start + "for (String name : coins.keySet()) coins.put(name, 5);", "List<String> names = new CopyOnWriteArrayList<>();\nfor (String name : names) names.remove(name);");
	}

	@Test
	void whatCanBeNull() {
		String click = "on(PlayerInteractEvent.class, event -> {\n\t%s\n});";
		assertTip("event.getItem() is null when their hand is empty. Look first: if (event.getItem() != null) { ... }", click.formatted("if (event.getItem().getType() == Material.STICK) log(1);"));
		assertTip("item is null when their hand is empty. Look first: if (item != null) { ... }",
				click.formatted("ItemStack item = event.getItem();\n\tif (item.getType() == Material.STICK) log(item.getAmount());"));
		assertTip("event.getClickedBlock() is null when they click into the air. Look first: if (event.getClickedBlock() != null) { ... }", click.formatted("event.getClickedBlock().breakNaturally();"));
		assertTip("killer is null when no player did it. Look first: if (killer != null) { ... }",
				"on(PlayerDeathEvent.class, event -> {\n\tPlayer killer = event.getPlayer().getKiller();\n\tkiller.setHealth(20);\n});");
		assertTip("player(\"Steve\") is null when they aren't online. Look first: if (player(\"Steve\") != null) { ... }", "player(\"Steve\").setHealth(20);");
		assertNone(click.formatted("if (event.getItem() == null || event.getItem().getType() != Material.STICK) return;\n\tevent.getItem().setAmount(5);"));
		assertNone(click.formatted("ItemStack item = event.getItem();\n\tif (item != null && item.getType() == Material.STICK) log(1);"));
		assertNone(click.formatted("if (event.getAction() == Action.RIGHT_CLICK_BLOCK) event.getClickedBlock().breakNaturally();"));
		assertNone(click.formatted("Player other = player(\"Steve\");\n\treturn;"), "ScriptItem wand = customItem(\"wand\", item(\"stick\"));\nwand.onRightClick((player, event) -> event.getItem().setAmount(1));");
	}

	@Test
	void theMethodsAreThere() {
		List<String> missing = new ArrayList<>();
		for (String name : NothingTips.NOTHING.keySet()) {
			int dot = name.lastIndexOf('.');
			try {
				// The class itself needs a server, but its methods don't.
				Class<?> type = Class.forName(name.substring(0, dot), false, getClass().getClassLoader());
				if (Arrays.stream(type.getDeclaredMethods()).noneMatch(method -> method.getName().equals(name.substring(dot + 1)))) missing.add(name);
			} catch (ClassNotFoundException e) {
				missing.add(name);
			}
		}
		assertEquals(List.of(), missing);
	}

	@Test
	void variablesThatGetSomethingElse() {
		assertNone("Player target = player(\"Steve\");\nfor (Player each : Bukkit.getOnlinePlayers()) {\n\ttarget = each;\n\ttarget.setHealth(20);\n}");
		String field = "public class Hello extends Script {\n\tprivate Player last = player(\"Steve\");\n\tpublic void load() {\n\t\ton(PlayerJoinEvent.class, event -> {%s\n\t\t\tlast.setHealth(20);\n\t\t});\n\t}\n}";
		assertTip("last is null when they aren't online. Look first: if (last != null) { ... }", tips(field.formatted("")));
		assertEquals(List.of(), tips(field.formatted("\n\t\t\tthis.last = event.getPlayer();")));
	}

	@Test
	void eventsThatNeverHaveAPlayer() {
		String spawn = "on(EntitySpawnEvent.class, event -> {\n\t%s\n});";
		String tip = "EntitySpawnEvent is for mobs and things, and never for players. When someone joins, that's PlayerJoinEvent, and after a death it's PlayerRespawnEvent.";
		assertTip(tip, spawn.formatted("if (event.getEntityType() == EntityType.PLAYER) log(1);"), spawn.formatted("if (EntityType.PLAYER == event.getEntityType()) log(1);"),
				spawn.formatted("if (event.getEntityType().equals(EntityType.PLAYER)) log(1);"), spawn.formatted("if (event.getEntity().getType() == EntityType.PLAYER) log(1);"));
		assertTip(tip, spawn.formatted("if (event.getEntity() instanceof Player) log(1);"), spawn.formatted("if (event.getEntity() instanceof Player player) send(player, \"Hi\");"),
				spawn.formatted("if (event.getEntity() instanceof Player player && player.isOp()) {\n\t\tplayer.setGlowing(true);\n\t}"),
				spawn.formatted("if (event.getEntity() instanceof Cow) {\n\t\treturn;\n\t} else if (event.getEntity() instanceof Player) {\n\t\tlog(1);\n\t}"),
				spawn.formatted("if (event.getEntity() instanceof Cow || event.getEntity() instanceof Player) event.getEntity().setGlowing(true);"));
		assertTip(tip, spawn.formatted("Player player = (Player) event.getEntity();\n\tsend(player, \"Hi\");"), spawn.formatted("((Player) event.getEntity()).setHealth(20);"),
				"on(EntitySpawnEvent.class, EventPriority.HIGH, event -> send((Player) event.getEntity(), \"Hi\"));");
		assertTip(tip, spawn.formatted("Entity entity = event.getEntity();\n\tif (entity instanceof Player) log(1);"),
				spawn.formatted("var entity = event.getEntity();\n\tif (entity.getType() == EntityType.PLAYER) log(1);"),
				spawn.formatted("Entity entity = event.getEntity();\n\tPlayer player = (Player) entity;\n\tsend(player, \"Hi\");"),
				spawn.formatted("EntityType type = event.getEntityType();\n\tif (type == EntityType.PLAYER) log(1);"),
				spawn.formatted("if (event.getEntity() instanceof LivingEntity mob && mob instanceof Player) log(1);"));
		assertTip(tip, spawn.formatted("switch (event.getEntityType()) {\n\t\tcase COW -> log(1);\n\t\tcase PLAYER -> log(2);\n\t\tdefault -> {}\n\t}"),
				spawn.formatted("switch (event.getEntityType()) {\n\t\tcase PLAYER:\n\t\t\tlog(1);\n\t\t\tbreak;\n\t}"),
				spawn.formatted("switch (event.getEntity()) {\n\t\tcase Player player -> send(player, \"Hi\");\n\t\tdefault -> {}\n\t}"));
	}

	/** The rest of the code is for players then, and never runs. */
	@Test
	void onlyPlayersGoOn() {
		String spawn = "on(CreatureSpawnEvent.class, event -> {\n\t%s\n});";
		String tip = "CreatureSpawnEvent is for mobs and things, and never for players. When someone joins, that's PlayerJoinEvent, and after a death it's PlayerRespawnEvent.";
		assertTip(tip, spawn.formatted("if (!(event.getEntity() instanceof Player player)) return;\n\tsend(player, \"Hi\");"),
				spawn.formatted("if (event.isCancelled() || !(event.getEntity() instanceof Player player)) return;\n\tsend(player, \"Hi\");"),
				spawn.formatted("if (event.getEntityType() != EntityType.PLAYER) {\n\t\tevent.setCancelled(true);\n\t\treturn;\n\t}\n\tlog(1);"),
				spawn.formatted("if (event.getEntityType() != EntityType.PLAYER) event.setCancelled(true);\n\telse log(1);"));
		assertTip(tip, spawn.formatted("boolean isPlayer = event.getEntity() instanceof Player;\n\tif (isPlayer) log(1);"),
				spawn.formatted("boolean isMob = event.getEntityType() != EntityType.PLAYER;\n\tif (isMob) return;\n\tlog(1);"),
				spawn.formatted("event.setCancelled(event.getEntity() instanceof Player);"),
				spawn.formatted("log(event.getEntity() instanceof Player player ? player.getName() : \"a mob\");"));
	}

	@Test
	void otherEventsWithoutPlayers() {
		String check = "on(%s.class, e -> {\n\tif (e.getEntity() instanceof Player) log(1);\n});";
		String things = " is for mobs and things, and never for players. ";
		for (String name : List.of("SpawnerSpawnEvent", "TrialSpawnerSpawnEvent")) {
			assertTip(name + things + "When someone joins, that's PlayerJoinEvent, and after a death it's PlayerRespawnEvent.", check.formatted(name));
		}
		assertTip("ItemSpawnEvent is for items, and never for players. When someone drops one, that's PlayerDropItemEvent.", check.formatted("ItemSpawnEvent"));
		assertTip("EntityRemoveEvent" + things + "When someone leaves, that's PlayerQuitEvent, and when they die it's PlayerDeathEvent.", check.formatted("EntityRemoveEvent"));
		assertTip("EntityTeleportEvent" + things + "For them it's PlayerTeleportEvent.", check.formatted("EntityTeleportEvent"));
		assertTip("EntityPortalEvent" + things + "For them it's PlayerPortalEvent.", check.formatted("EntityPortalEvent"));
		assertTip("EntityMoveEvent" + things + "For them it's PlayerMoveEvent.", check.formatted("io.papermc.paper.event.entity.EntityMoveEvent"));
		assertTip("e.getEntity() is the mob, and never a player. e.getTarget() is who it goes after.", check.formatted("EntityTargetEvent"), check.formatted("EntityTargetLivingEntityEvent"));
		assertTip("e.getEntity() is the projectile, like an arrow, and never a player. e.getEntity().getShooter() is who shot it.", check.formatted("ProjectileLaunchEvent"));
		assertTip("e.getEntity() is the projectile, like an arrow, and never a player. e.getHitEntity() is who it hit, and e.getEntity().getShooter() who shot it.",
				check.formatted("ProjectileHitEvent"));
	}

	@Test
	void eventsWithPlayers() {
		String check = "on(%s.class, event -> {\n\tif (event.getEntity() instanceof Player player) send(player, \"Hi\");\n\tif (event.getEntityType() == EntityType.PLAYER) log(1);\n});";
		assertNone(check.formatted("EntityDamageEvent"), check.formatted("EntityDeathEvent"), check.formatted("EntityPickupItemEvent"),
				check.formatted("com.destroystokyo.paper.event.entity.EntityAddToWorldEvent"));
		String spawn = "on(EntitySpawnEvent.class, event -> {\n\t%s\n});";
		assertNone(spawn.formatted("if (event.getEntity() instanceof Zombie || event.getEntityType() == EntityType.COW) log(1);"),
				spawn.formatted("for (Entity near : event.getEntity().getNearbyEntities(5, 5, 5)) if (near instanceof Player player) send(player, \"Hi\");"),
				spawn.formatted("Entity entity = event.getEntity();\n\tif (entity instanceof Projectile arrow && arrow.getShooter() instanceof Entity shooter) entity = shooter;\n\tif (entity instanceof Player) log(1);"));
		assertNone("on(ProjectileHitEvent.class, event -> {\n\tif (event.getHitEntity() instanceof Player || event.getEntity().getShooter() instanceof Player) log(1);\n});",
				"on(EntityTargetEvent.class, event -> {\n\tif (event.getTarget() instanceof Player) event.setCancelled(true);\n});");
	}

	/** Then the code does what it should. And sometimes it isn't clear if it waits for one. */
	@Test
	void playersAreLeftOut() {
		String spawn = "on(EntitySpawnEvent.class, event -> {\n\t%s\n});";
		assertNone(spawn.formatted("if (!(event.getEntity() instanceof Player)) event.setCancelled(true);"), spawn.formatted("if (event.getEntityType() != EntityType.PLAYER) event.setCancelled(true);"),
				spawn.formatted("if (!event.getEntityType().equals(EntityType.PLAYER)) {\n\t\tevent.setCancelled(true);\n\t\treturn;\n\t}"),
				spawn.formatted("if (!(event.getEntity() instanceof Player)) event.getEntity().setGlowing(true);\n\tlog(1);"),
				spawn.formatted("if (event.getEntity() instanceof Monster && !(event.getEntity() instanceof Player)) event.setCancelled(true);"));
		assertNone(spawn.formatted("if (event.getEntity() instanceof Player) return;\n\tevent.setCancelled(true);"),
				spawn.formatted("if (event.getEntity() instanceof Player || event.getEntity() instanceof Villager) {\n\t\treturn;\n\t}\n\tevent.setCancelled(true);"),
				spawn.formatted("if (event.getEntity() instanceof Player player) {\n\t\tif (!player.isOp()) return;\n\t}\n\tevent.setCancelled(true);"),
				spawn.formatted("if (event.getEntityType() == EntityType.PLAYER) {\n\t\tevent.setCancelled(false);\n\t} else {\n\t\tevent.setCancelled(true);\n\t}"),
				spawn.formatted("Entity entity = event.getEntity();\n\tif (!(entity instanceof Player) && entity instanceof LivingEntity mob) {\n\t\tmob.setGlowing(true);\n\t\treturn;\n\t}\n\tlog(1);"));
		assertNone(spawn.formatted("boolean isPlayer = event.getEntity() instanceof Player;\n\tif (!isPlayer) event.setCancelled(true);"),
				spawn.formatted("boolean isPlayer = event.getEntity() instanceof Player;\n\tif (chance(5)) isPlayer = true;\n\tif (isPlayer) log(1);"),
				spawn.formatted("boolean isPlayer = event.getEntity() instanceof Player;\n\tvars.set(\"last\", isPlayer);"),
				spawn.formatted("event.setCancelled(!(event.getEntity() instanceof Player));"), spawn.formatted("event.setCancelled(event.getEntity() instanceof Player ? false : true);"),
				spawn.formatted("switch (event.getEntityType()) {\n\t\tcase PLAYER, VILLAGER -> {}\n\t\tdefault -> event.setCancelled(true);\n\t}"),
				spawn.formatted("switch (event.getEntityType()) {\n\t\tcase PLAYER:\n\t\t\tbreak;\n\t\tdefault:\n\t\t\tevent.setCancelled(true);\n\t}"));
	}

	@Test
	void onePlayerTipForEachEvent() {
		String both = "event -> {\n\tif (event.getEntity() instanceof Player) {\n\t\tPlayer player = (Player) event.getEntity();\n\t\tsend(player, \"Hi\");\n\t}\n});";
		List<CompileError> found = tips(script("on(EntitySpawnEvent.class, " + both + "\non(EntitySpawnEvent.class, " + both));
		assertEquals(List.of(5, 11), found.stream().map(CompileError::line).toList());
		assertEquals("\t\t\tif (".length() + 1, found.getFirst().column());
		assertNone("on(EntitySpawnEvent.class, event -> {\n\tif (event.getEntity() instanceof Player) { // ok\n\t\tsend((Player) event.getEntity(), \"Hi\");\n\t}\n});");
		assertEquals(1, tips("public class Hello extends Script {\n\tpublic void load() {\n\t\ton(EntitySpawnEvent.class, this::spawned);\n\t}\n"
				+ "\tprivate void spawned(EntitySpawnEvent event) {\n\t\tif (event.getEntity() instanceof Player) log(1);\n\t}\n}").size());
	}

	/** Code with mistakes gets here too, before anyone hears about those. */
	@Test
	void variablesMadeOfThemselves() {
		for (String code : List.of("Entity entity = entity;\n\tif (entity instanceof Player) log(1);", "EntityType type = type.getType();\n\tif (type == EntityType.PLAYER) log(1);",
				"boolean isPlayer = event.getEntity() instanceof Player || isPlayer;\n\tif (isPlayer) log(1);",
				"new Object() {\n\t\tboolean isPlayer = event.getEntity() instanceof Player || isOther;\n\t\tboolean isOther = isPlayer;\n\t};")) {
			assertFalse(COMPILER.compile(Map.of("Hello", script("on(EntitySpawnEvent.class, event -> {\n\t" + code + "\n});")), Map.of()).ok(), code);
		}
	}

	@Test
	void okTurnsATipOff() {
		assertNone("broadcast(\"&aHi\"); // ok", "broadcast(\"&aHi\"); // OK, that's meant");
		assertTip("Codes like &a don't work here. Write <green>.", "broadcast(\"&aHi\"); // okay?");
	}

	@Test
	void everyClassOfAFile() {
		List<CompileError> found = tips("public class Hello extends Script {\n\tpublic void load() {\n\t\tbroadcast(\"&aHi\");\n\t}\n}\n\nclass Other {\n\tvoid hi() {\n\t\tScript.broadcast(\"&bHi\");\n\t}\n}\n");
		assertEquals(List.of(3, 9), found.stream().map(CompileError::line).toList());
		assertEquals("\t\tScript.broadcast(\"&bHi\");", found.getLast().sourceLine());
		assertEquals(20, found.getLast().column());
	}

	private static void assertTip(String expected, String... inLoad) {
		for (String code : inLoad) assertEquals(List.of(expected), tips(script(code)).stream().map(CompileError::message).toList(), code);
	}

	private static void assertTip(String expected, List<CompileError> found) {
		assertEquals(List.of(expected), found.stream().map(CompileError::message).toList());
	}

	private static void assertNone(String... inLoad) {
		for (String code : inLoad) assertEquals(List.of(), tips(script(code)).stream().map(CompileError::message).toList(), code);
	}

	private static String script(String inLoad) {
		return "public class Hello extends Script {\n\t@Override\n\tpublic void load() {\n\t\t" + inLoad.replace("\n", "\n\t\t") + "\n\t}\n}\n";
	}

	private static List<CompileError> tips(String script) {
		CompileResult result = COMPILER.compile(Map.of("Hello", script), Map.of());
		assertTrue(result.ok(), () -> result.errors() + "\n" + script);
		return result.tips();
	}
}
