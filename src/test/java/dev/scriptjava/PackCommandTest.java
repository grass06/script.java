package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** /script pack. */
class PackCommandTest {
	private static final int GAME_PORT = 25565;
	private static final String TRY_YOURSELF = "Some servers can't reach themselves, so try it in your browser too. When that can't download it either:";
	private static final String RELOAD = "- Use /script reload all after you change something there.";

	@TempDir
	Path folder;
	private final YamlConfiguration config = new YamlConfiguration();
	private final Settings settings = new Settings(() -> config);
	private final FakePlatform platform = new FakePlatform();
	private final FakeSender steve = FakeSender.player("Steve");
	private final FakeSender console = FakeSender.console();
	private PackFolder pack;
	private WebPages pages;
	private PackDelivery delivery;
	private PackCommand command;

	@BeforeEach
	void setUp() throws Exception {
		pack = new PackFolder(folder, _ -> {});
		pages = new WebPages(pack, platform.websites(), settings, GAME_PORT, _ -> {});
		delivery = new PackDelivery(pack, pages, settings, _ -> {});
		command = new PackCommand(platform, settings, pack, pages, delivery);
		platform.online.add(steve.player());
		join(steve, "127.0.0.1");
		// The port of the game needs a server.
		config.set("web-port", freePort());
		settings.read();
	}

	@AfterEach
	void close() {
		pages.close();
	}

	private static int freePort() throws IOException {
		try (ServerSocket free = new ServerSocket(0)) {
			return free.getLocalPort();
		}
	}

	private static void join(FakeSender player, String host) {
		player.joined = InetSocketAddress.createUnresolved(host, GAME_PORT);
	}

	private void makePack() throws IOException {
		ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", folder.resolve("ruby.png").toFile());
		pack.read();
		pages.update();
		delivery.tellAll(platform.players());
	}

	private List<String> run(FakeSender who) {
		who.received.clear();
		command.run(who.sender());
		return who.messages();
	}

	private String address(String start) {
		return "They download it from " + start + "/script.java/" + pack.pack().hash() + ".zip";
	}

	@Test
	void saysWhereItIs() throws Exception {
		assertEquals(List.of("There's no resource pack. Put pictures, sounds or 3D models in the folder plugins/script.java/pack, and players get one with them."), run(steve));
		makePack();
		String address = address("http://127.0.0.1:" + settings.webPort());
		assertEquals(List.of("The resource pack for players has 1 file, 2 KB.", "Their games didn't answer yet: Steve.", address,
				"The server tried that itself, and it works."), run(steve));
		assertEquals(address.substring(address.indexOf("http")), ((ClickEvent.Payload.Text) steve.received.get(2).clickEvent().payload()).value());
		// The console joins with no address, so it's the one of someone else.
		assertEquals(address, run(console).get(2));
		platform.online.clear();
		assertEquals(List.of("The resource pack for players has 1 file, 2 KB.", "They download it from the address that they join with, on port " + settings.webPort()
				+ ". Use this command while someone is online, and it tries that."), run(console));
	}

	@Test
	void saysWhoHasIt() throws Exception {
		List<FakeSender> others = new ArrayList<>();
		for (String name : List.of("Alex", "Bea", "Carl", "Dan", "Eve")) {
			FakeSender other = FakeSender.player(name);
			join(other, "127.0.0.1");
			others.add(other);
			platform.online.add(other.player());
		}
		makePack();
		steve.answerPack(ResourcePackStatus.ACCEPTED);
		steve.answerPack(ResourcePackStatus.SUCCESSFULLY_LOADED);
		others.get(0).answerPack(ResourcePackStatus.DECLINED);
		others.get(1).answerPack(ResourcePackStatus.FAILED_DOWNLOAD);
		others.get(2).answerPack(ResourcePackStatus.FAILED_RELOAD);
		others.get(3).answerPack(ResourcePackStatus.DOWNLOADED);
		others.get(4).answerPack(ResourcePackStatus.SUCCESSFULLY_LOADED);
		assertEquals(List.of("These players have it: Steve, Eve.", "Their games didn't answer yet: Dan.",
				"They don't want it: Alex. In their list of servers, they can click on Edit and turn on the resource packs.",
				"Their games can't download it: Bea.", "Their games can't use it: Carl. The logs of their games say why."), run(console).subList(1, 6));
		platform.online.clear();
		for (int i = 0; i < 25; i++) platform.online.add(FakeSender.player("P" + i).player());
		assertTrue(run(console).get(1).endsWith(", P18, P19 and 5 more."), console.messages().toString());
	}

	@Test
	void saysWhatToDoWhenItDoesntWork() throws Exception {
		int closed = freePort();
		config.set("web-address", "127.0.0.1:" + closed);
		settings.read();
		makePack();
		List<String> said = run(steve);
		assertEquals(address("http://127.0.0.1:" + closed), said.get(2));
		assertTrue(said.get(3).startsWith("The server tried that itself, and it doesn't work. 127.0.0.1 doesn't answer"), said.get(3));
		assertEquals(List.of(TRY_YOURSELF, "- Port " + settings.webPort() + " has to be open. Many hosts have a page on their website where you can add it.",
				"- When your host shows another number for that port, write that one in web-address in config.yml, like \"127.0.0.1:25570\".",
				"- Is web-address in config.yml right? It's \"127.0.0.1:" + closed + "\" now.", RELOAD), said.subList(4, said.size()));

		// Another website is there.
		try (TestWebsite website = new TestWebsite()) {
			config.set("web-address", website.address(""));
			settings.read();
			assertEquals("The server tried that itself, and it doesn't work. Something else answers there, with error 404.", run(steve).get(3));
			website.page("/script.java/" + pack.pack().hash() + ".zip", "Welcome!");
			assertEquals("The server tried that itself, and it doesn't work. Something else answers there.", run(steve).get(3));
		}
	}

	@Test
	void thePortOfTheGameCanBeClosedForThis() throws Exception {
		makePack();
		// Like when the host only lets the game through.
		config.set("web-port", 0);
		settings.read();
		join(steve, "127.0.0.1");
		steve.joined = InetSocketAddress.createUnresolved("127.0.0.1", freePort());
		List<String> said = run(steve);
		assertEquals(List.of(TRY_YOURSELF, "- Many hosts only let the game through on its port. Add a second port on the website of your host, and write its number in"
				+ " web-port in config.yml.", RELOAD), said.subList(4, said.size()));
		// Without a server, it can't be on that port at all.
		pages.update();
		assertEquals("The port of the game can't have web pages or the resource pack on this server. Set web-port in config.yml to another port that players can reach.",
				run(steve).getLast());
	}

	@Test
	void saysWhatIsWrongWithFiles() throws Exception {
		Files.writeString(folder.resolve("broken.png"), "no picture");
		pack.read();
		assertEquals(pack.problems().getFirst(), run(steve).getFirst());
		assertTrue(steve.messages().getFirst().contains("broken.png"), steve.messages().toString());
		Files.delete(folder.resolve("broken.png"));
		pack.read();
		assertEquals(1, run(steve).size());
	}
}
