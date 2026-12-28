package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.internal.ScriptClassLoader;
import io.papermc.paper.advancement.AdvancementDisplay.Frame;
import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerQuitEvent.QuitReason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AdvancementTest extends RunningScriptTest {
	private final Player steve = FakeSender.player("Steve").player();
	private final Player alex = FakeSender.player("Alex").player();
	private final FakeAdvancements games = platform.games;
	private final FakeItem icon = new FakeItem("stick");

	@BeforeEach
	void setUp() {
		platform.online.add(steve);
	}

	private void join(Player player) {
		platform.online.add(player);
		platform.fire(new PlayerJoinEvent(player, Component.empty()));
	}

	private void leave(Player player) {
		platform.fire(new PlayerQuitEvent(player, Component.empty(), QuitReason.DISCONNECTED));
		platform.online.remove(player);
		games.forget(player);
	}

	@Test
	void playersSeeThemInTabs() throws Throwable {
		start(script -> {
			ScriptAdvancement start = script.customAdvancement("Start", icon, "<gold>My server", "Welcome!").needs(0);
			ScriptAdvancement miner = script.customAdvancement("miner", icon, "Miner", "Break 100 stones").after(start).needs(100);
			script.customAdvancement("rich", icon, "Rich", "Have 1000 coins").after("START").frame(Frame.GOAL);
			script.customAdvancement("digger", icon, "Digger", "Break 1000 stones").after(miner).needs(1000);
			script.customAdvancement("deep", icon, "Deep", "Dig to bedrock").after(miner);
			script.customAdvancement("other", icon, "Another tab", "");
		});
		assertEquals(List.of(), games.of(steve));
		platform.tick(3);
		assertEquals(List.of("start 1/1", "miner 0/100", "digger 0/1000", "deep 0/1", "rich 0/1", "other 0/1"), games.of(steve));
		// Each end has its own row, and what's before them is in the middle.
		assertEquals(List.of("start 0 1.25", "miner 1 0.5", "digger 2 0.0", "deep 2 1.0", "rich 1 2.0", "other 0 0.0"), games.places(steve));
		assertEquals(ScriptAdvancement.USUAL_BACKGROUND, games.look(steve, "start").background());
		assertNull(games.look(steve, "miner").background());
		assertEquals("Welcome!", FakeSender.plain(games.look(steve, "start").text()));
		assertEquals(Frame.GOAL, games.look(steve, "rich").frame());
		// Nobody gets a toast for the one that everyone has.
		assertEquals(List.of(), games.toasts);
		assertEquals(Map.of("Advancements", List.of("deep", "digger", "miner", "other", "rich", "start")), runtime.parts());
	}

	@Test
	void countsSteps() throws Throwable {
		ScriptAdvancement[] miner = new ScriptAdvancement[1];
		start(script -> miner[0] = script.customAdvancement("miner", icon, "<red>Miner", "Break 3 stones").needs(3)
				.onDone(player -> heard.add(player.getName() + " did it")));
		platform.tick(3);
		miner[0].add(steve, 1);
		miner[0].add(steve, 0.5);
		assertEquals(1, miner[0].count(steve));
		platform.tick(1);
		assertEquals(List.of("miner 1/3"), games.of(steve));
		int sent = games.sent;
		miner[0].add(steve, 0.25);
		platform.tick(1);
		assertEquals(sent, games.sent);
		miner[0].set(steve, 2);
		miner[0].set(steve, -5);
		assertEquals(0, miner[0].count(steve));
		assertFalse(miner[0].isDone(steve));
		assertEquals(List.of(), heard);

		miner[0].set(steve, 7);
		assertTrue(miner[0].isDone(steve));
		assertEquals(3, miner[0].count(steve));
		platform.tick(1);
		assertEquals(List.of("miner 3/3"), games.of(steve));
		assertEquals(List.of("Steve miner"), games.toasts);
		assertEquals(List.of("type.advancement.task(Steve, square_brackets(Miner))"), games.said);
		assertEquals(List.of("Steve did it"), heard);

		// Once is enough, and it stays.
		miner[0].add(steve, 1);
		miner[0].set(steve, 0);
		miner[0].give(steve);
		platform.tick(1);
		assertTrue(miner[0].isDone(steve));
		assertEquals(1, heard.size());
		assertEquals(1, games.toasts.size());

		miner[0].take(steve);
		platform.tick(1);
		assertEquals(0, miner[0].count(steve));
		assertEquals(List.of("miner 0/3"), games.of(steve));
		assertNull(Script.vars.of(steve).get("advancements.miner"));
		miner[0].give(steve);
		platform.tick(1);
		assertEquals(List.of("Steve did it", "Steve did it"), heard);
	}

	@Test
	void hiddenOnesShowWhenTheyAreDone() throws Throwable {
		ScriptAdvancement[] secret = new ScriptAdvancement[2];
		start(script -> {
			ScriptAdvancement start = script.customAdvancement("start", icon, "Start", "");
			secret[0] = script.customAdvancement("secret", icon, "Secret", "Find the cave").after(start).hidden().quiet();
			secret[1] = script.customAdvancement("deeper", icon, "Deeper", "Find the lake in it").after(secret[0]);
		});
		platform.tick(3);
		assertEquals(List.of("start 0/1"), games.of(steve));
		secret[0].give(steve);
		platform.tick(1);
		assertEquals(List.of("start 0/1", "secret 1/1", "deeper 0/1"), games.of(steve));
		assertEquals(List.of("Steve secret"), games.toasts);
		assertEquals(List.of(), games.said);
		secret[0].take(steve);
		platform.tick(1);
		assertEquals(List.of("start 0/1"), games.of(steve));
		// Then the way to it shows too.
		secret[1].give(steve);
		platform.tick(1);
		assertEquals(List.of("start 0/1", "secret 0/1", "deeper 1/1"), games.of(steve));
	}

	@Test
	void whoJoinsGetsThem() throws Throwable {
		ScriptAdvancement[] welcome = new ScriptAdvancement[1];
		start(script -> {
			welcome[0] = script.customAdvancement("welcome", icon, "Welcome", "Join the server");
			script.on(PlayerJoinEvent.class, event -> welcome[0].give(event.getPlayer()));
		});
		platform.tick(3);
		join(alex);
		platform.tick(1);
		assertEquals(List.of(), games.of(alex));
		platform.tick(1);
		assertEquals(List.of("welcome 1/1"), games.of(alex));
		assertEquals(List.of("Alex welcome"), games.toasts);
		assertEquals(List.of("welcome 0/1"), games.of(steve));

		// Next time it's not new.
		leave(alex);
		platform.tick(1);
		join(alex);
		platform.tick(2);
		assertEquals(List.of("welcome 1/1"), games.of(alex));
		assertEquals(1, games.toasts.size());
		assertEquals(1, games.said.size());

		// The server sends its own ones again then, and that takes away all others.
		games.forget(alex);
		games.forget(steve);
		// Only a real server can make this event.
		platform.listeners.stream().filter(listening -> listening.type() == ServerResourcesReloadedEvent.class).forEach(listening -> listening.handler().accept(null));
		platform.tick(2);
		assertEquals(List.of("welcome 1/1"), games.of(alex));
		assertEquals(List.of("welcome 0/1"), games.of(steve));
		assertEquals(1, games.toasts.size());
	}

	@Test
	void stepsStayWhenTheScriptReloads() throws Throwable {
		ScriptAdvancement[] miner = new ScriptAdvancement[1];
		start(script -> miner[0] = script.customAdvancement("miner", icon, "Miner", "Break 10 stones").needs(10));
		platform.tick(3);
		miner[0].add(steve, 4);
		platform.tick(1);
		runtime.close();
		platform.tick(1);
		assertEquals(List.of(), games.of(steve));

		ScriptRuntime second = runtime(new ScriptClassLoader(Map.of(), getClass().getClassLoader()));
		start(second, script -> script.customAdvancement("miner", icon, "Miner", "Break 5 stones").needs(5).onDone(_ -> heard.add("second")));
		platform.tick(1);
		assertEquals(List.of("miner 4/5"), games.of(steve));
		// Another script can still have the old one.
		miner[0].add(steve, 1);
		platform.tick(1);
		assertEquals(List.of("miner 5/5"), games.of(steve));
		assertEquals(List.of("second"), heard);
		assertTrue(Script.customAdvancement("Miner").isDone(steve));
		second.close();
		assertNull(Script.customAdvancement("miner"));
	}

	@Test
	void aWrongPlaceIsInTheConsole() throws Throwable {
		start(script -> {
			script.customAdvancement("miner", icon, "Miner", "").after("mainer");
			script.customAdvancement("a", icon, "A", "").after("b");
			script.customAdvancement("b", icon, "B", "").after("a");
		});
		platform.tick(3);
		assertEquals(List.of("miner 0/1", "b 0/1", "a 0/1"), games.of(steve));
		List<String> problems = List.of("[Test] The advancement 'miner' comes after 'mainer', but there's none with that name. So it has its own tab.",
				"[Test] The advancement 'b' can't come after 'a', because that one comes after it. So it has its own tab.");
		assertEquals(problems, platform.logged());
		platform.advancements().refresh();
		platform.tick(1);
		assertEquals(problems, platform.logged());
	}

	@Test
	void theTextCanBeDifferentForEveryone() throws Throwable {
		platform.online.add(alex);
		start(script -> {
			script.placeholder("me", Player::getName);
			script.customAdvancement("one", icon, "One", "Hi %script_me%");
			script.customAdvancement("two", icon, "Two", "");
		});
		platform.tick(3);
		assertEquals("Hi Steve", FakeSender.plain(games.look(steve, "one").text()));
		assertEquals("Hi Alex", FakeSender.plain(games.look(alex, "one").text()));
		// What's the same for everyone is only made once.
		assertEquals(3, games.made);
	}

	@Test
	void aLotOfStepsShowInHundredParts() throws Throwable {
		ScriptAdvancement[] rich = new ScriptAdvancement[1];
		start(script -> rich[0] = script.customAdvancement("rich", icon, "Rich", "Have a million").needs(1_000_000));
		rich[0].set(steve, 519_999);
		platform.tick(3);
		assertEquals(List.of("rich 51/100"), games.of(steve));
		rich[0].set(steve, 999_999);
		platform.tick(1);
		assertEquals(List.of("rich 99/100"), games.of(steve));
	}

	@Test
	void everythingElseWorksWhenTheServerIsTooDifferent() throws Throwable {
		games.isBroken = true;
		ScriptAdvancement[] miner = new ScriptAdvancement[1];
		start(script -> {
			miner[0] = script.customAdvancement("miner", icon, "Miner", "").onDone(_ -> heard.add("done"));
			script.customAdvancement("digger", icon, "Digger", "").after(miner[0]);
		});
		platform.tick(3);
		miner[0].give(steve);
		platform.tick(1);
		assertEquals(List.of("done"), heard);
		assertEquals(List.of("Players can't see the advancements of scripts on this server, but everything else about them works: "
				+ "java.lang.NoSuchMethodException: nothing"), platform.logged());
	}

	@Test
	void worksInTheChatToo() throws Throwable {
		ScriptAdvancement[] talker = new ScriptAdvancement[1];
		start(script -> talker[0] = script.customAdvancement("talker", icon, "Talker", "").onDone(_ -> heard.add(Thread.currentThread().getName())));
		platform.tick(3);
		Thread chat = new Thread(() -> talker[0].give(steve));
		chat.start();
		chat.join();
		assertFalse(talker[0].isDone(steve));
		platform.tick(2);
		assertEquals(List.of(Thread.currentThread().getName()), heard);
		assertEquals(List.of("talker 1/1"), games.of(steve));
	}

	@Test
	void saysWhatIsWrong() throws Throwable {
		start(script -> {
			assertEquals("'my miner' can't be the name of an advancement. Use letters, numbers, - and _, like \"miner\".",
					assertThrows(IllegalArgumentException.class, () -> script.customAdvancement("my miner", icon, "Miner", "")).getMessage());
			assertEquals("An advancement can't have -1 steps.",
					assertThrows(IllegalArgumentException.class, () -> script.customAdvancement("miner", icon, "Miner", "").needs(-1)).getMessage());
		});
	}

	@Test
	void aFewPartsAreEnoughForAllSteps() {
		assertEquals(List.of(1, 2, 4, 8, 16, 32, 37), BukkitAdvancements.parts(100));
		for (int steps : new int[] {1, 2, 3, 10, 64, 100, 777}) {
			List<Integer> parts = BukkitAdvancements.parts(steps);
			for (int done = 0; done <= steps; done++) {
				assertEquals(done, BukkitAdvancements.partsOf(done, parts).stream().mapToInt(parts::get).sum(), done + " of " + steps);
			}
		}
	}
}
