package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.Advancements.Look;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import org.bukkit.entity.Player;

/** Does what the games of players do with advancements. Like them, it only knows what was sent. */
final class FakeAdvancements implements Advancements.Sender {
	private static final class Game {
		final Map<String, Look> looks = new LinkedHashMap<>();
		final Map<String, Integer> steps = new HashMap<>();
	}

	private final Map<Player, Game> games = new HashMap<>();
	/** Like "Steve miner". */
	final List<String> toasts = new ArrayList<>();
	final List<String> said = new ArrayList<>();
	/** How many were made, and how often something was sent. */
	int made;
	int sent;
	boolean isBroken;

	/** Like "miner 3/100". */
	List<String> of(Player player) {
		Game game = game(player);
		return game.looks.values().stream().map(look -> look.name() + " " + game.steps.get(look.name()) + "/" + look.steps()).toList();
	}

	Look look(Player player, String name) {
		return game(player).looks.get(name);
	}

	/** Like "miner 1 0.5", with the column first. */
	List<String> places(Player player) {
		return game(player).looks.values().stream().map(look -> look.name() + " " + (int) look.column() + " " + look.row()).toList();
	}

	/** A game that was started again. */
	void forget(Player player) {
		games.remove(player);
	}

	private Game game(Player player) {
		return games.computeIfAbsent(player, _ -> new Game());
	}

	@Override
	public Object prepare(Look look) throws ReflectiveOperationException {
		if (isBroken) throw new NoSuchMethodException("nothing");
		made++;
		return look;
	}

	@Override
	public void send(Player to, List<Object> added, List<String> removed, Map<Object, Integer> progress, boolean hasToasts) {
		sent++;
		Game game = game(to);
		for (String name : removed) {
			assertTrue(game.looks.containsKey(name), "The game doesn't know " + name);
			remove(game, name);
		}
		for (Object one : added) {
			Look look = (Look) one;
			assertTrue(look.before() == null || game.looks.containsKey(look.before()), "There's nothing before " + look.name());
			assertNull(game.looks.put(look.name(), look), look.name() + " is there two times");
		}
		progress.forEach((one, steps) -> {
			Look look = (Look) one;
			assertSame(look, game.looks.get(look.name()), "The game knows another " + look.name());
			game.steps.put(look.name(), steps);
			if (hasToasts && steps == look.steps()) toasts.add(to.getName() + " " + look.name());
		});
	}

	private static void remove(Game game, String name) {
		game.looks.remove(name);
		game.steps.remove(name);
		List<String> next = game.looks.values().stream().filter(look -> name.equals(look.before())).map(Look::name).toList();
		next.forEach(each -> remove(game, each));
	}

	@Override
	public void tellEveryone(Player player, Component message) {
		said.add(words(message));
	}

	/** Texts that the game translates have only their name here, like "square_brackets(Miner)". */
	private static String words(Component text) {
		if (!(text instanceof TranslatableComponent translated)) return FakeSender.plain(text);
		return translated.key().replace("chat.", "") + translated.arguments().stream().map(each -> words(each.asComponent())).collect(Collectors.joining(", ", "(", ")"));
	}
}
