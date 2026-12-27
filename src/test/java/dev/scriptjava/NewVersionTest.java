package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.player.PlayerJoinEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** This one is always 1.5.0 here. */
class NewVersionTest {
	private final YamlConfiguration config = new YamlConfiguration();
	private final Settings settings = new Settings(() -> config);
	private final FakePlatform platform = new FakePlatform();
	private final FakeSender admin = FakeSender.player("Steve", "script.admin");
	private final FakeSender player = FakeSender.player("Alex");
	private NewVersion.Source source;
	private final NewVersion newVersion = new NewVersion(platform, settings, () -> source.newest());

	@BeforeEach
	void setUp() {
		config.set("look-for-updates", true);
		settings.read();
		platform.online.addAll(List.of(admin.player(), player.player()));
	}

	private void look(String newest) {
		source = () -> newest;
		newVersion.look();
	}

	private void join(FakeSender who) {
		newVersion.onJoin(new PlayerJoinEvent(who.player(), Component.empty()));
	}

	@Test
	void adminsHearAboutIt() {
		look("1.6.0\n");
		assertEquals(List.of("script.java 1.6.0 is out, and this server has 1.5.0. Get it at https://hangar.papermc.io/grass06/ScriptJava"), platform.logged());
		assertEquals(List.of("script.java 1.6.0 is out, and this server has 1.5.0. Click here to get it."), admin.messages());
		assertEquals(ClickEvent.openUrl("https://hangar.papermc.io/grass06/ScriptJava"), admin.received.getFirst().clickEvent());
		assertEquals(List.of(), player.messages());
		// Once is enough.
		look("1.6.0");
		join(admin);
		assertEquals(1, admin.received.size());
		assertEquals(1, platform.logged().size());
		look("1.7.0");
		assertEquals(2, admin.received.size());
		assertEquals(2, platform.logged().size());
	}

	@Test
	void whoJoinsLaterHearsAboutItToo() {
		FakeSender later = FakeSender.player("Bob", "script.admin");
		join(later);
		look("1.6.0");
		assertEquals(List.of(), later.messages());
		join(later);
		join(later);
		join(player);
		assertEquals(1, later.messages().size());
		assertEquals(List.of(), player.messages());
	}

	@Test
	void onlyNewerOnesCount() {
		for (String other : List.of("1.5.0", "1.4.9", "1.4.10", "1.5", "0.9.9")) look(other);
		assertEquals(List.of(), platform.logged());
		for (String newer : List.of("1.5.1", "1.10.0", "2.0")) look(newer);
		assertEquals(3, platform.logged().size());
	}

	/** Nobody has to do anything about it, so nobody hears about it. */
	@Test
	void nothingHappensWhenTheWebsiteIsNotThere() {
		for (String nonsense : List.of("", "<!DOCTYPE html><html>9.9.9</html>", "404 page not found", "{\"version\": \"9.9.9\"}", "9.9.9 <red>now")) look(nonsense);
		source = () -> {
			throw new IOException("no internet");
		};
		newVersion.look();
		assertEquals(List.of(), platform.logged());
		assertEquals(List.of(), admin.messages());
	}

	@Test
	void itCanBeTurnedOff() {
		look("1.6.0");
		config.set("look-for-updates", false);
		settings.read();
		source = () -> {
			throw new AssertionError("it asked");
		};
		newVersion.look();
		FakeSender later = FakeSender.player("Bob", "script.admin");
		join(later);
		assertEquals(List.of(), later.messages());
	}
}
