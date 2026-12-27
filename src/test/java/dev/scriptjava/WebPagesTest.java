package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Pages of scripts in a real browser, more or less. */
class WebPagesTest extends RunningScriptTest {
	private final YamlConfiguration config = new YamlConfiguration();
	private final Settings settings = new Settings(() -> config);
	private final List<String> logged = new ArrayList<>();
	private final HttpClient browser = HttpClient.newHttpClient();
	private WebPages pages;

	@BeforeEach
	void open() throws Exception {
		try (ServerSocket free = new ServerSocket(0)) {
			config.set("web-port", free.getLocalPort());
		}
		settings.read();
		pages = new WebPages(new PackFolder(settingsFolder, _ -> {}), platform.websites(), settings, 25565, logged::add);
		platform.websites().whenChanged(pages::update);
		WebPages.current = pages;
	}

	@AfterEach
	void close() {
		pages.close();
		WebPages.current = null;
	}

	private HttpRequest.Builder to(String path) {
		return HttpRequest.newBuilder(URI.create("http://localhost:" + settings.webPort() + path));
	}

	private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
		CompletableFuture<HttpResponse<String>> answer = browser.sendAsync(request.build(), BodyHandlers.ofString());
		tickUntil(answer::isDone);
		return answer.get();
	}

	@Test
	void browsersFindThem() throws Throwable {
		assertThrows(ConnectException.class, () -> browser.send(to("/top").build(), BodyHandlers.ofString()));
		start(script -> {
			script.website("/top", _ -> Script.page("<gold>Top").row("Steve", 12));
			script.website("/say/<name>", visit -> visit.method() + " " + visit.get("name") + " " + visit.get("text") + " " + visit.header("X-Key"));
		});
		HttpResponse<String> top = send(to("/top"));
		assertEquals(200, top.statusCode());
		assertEquals("text/html; charset=utf-8", top.headers().firstValue("Content-Type").orElseThrow());
		assertEquals("nosniff", top.headers().firstValue("X-Content-Type-Options").orElseThrow());
		assertTrue(top.body().contains("<td>Steve</td><td class=\"number\">12</td>"), top.body());

		HttpRequest.Builder form = to("/say/St%C3%A9ve").header("Content-Type", "application/x-www-form-urlencoded").header("X-Key", "secret");
		assertEquals("POST Stéve a b&c secret", send(form.POST(BodyPublishers.ofString("text=a+b%26c"))).body());
		assertEquals(404, send(to("/other")).statusCode());

		HttpResponse<String> font = send(to("/script.java/monocraft.woff2"));
		assertEquals("font/woff2", font.headers().firstValue("Content-Type").orElseThrow());
		assertTrue(font.headers().firstValue("Cache-Control").orElseThrow().contains("immutable"));
		assertTrue(font.body().startsWith("wOF2"));

		runtime.close();
		assertThrows(ConnectException.class, () -> browser.send(to("/top").build(), BodyHandlers.ofString()));
		assertEquals(List.of(), logged);
	}

	@Test
	void playersGetALink() throws Throwable {
		FakeSender steve = FakeSender.player("Steve");
		steve.joined = InetSocketAddress.createUnresolved("play.example.com", 25565);
		assertEquals("http://play.example.com:" + settings.webPort() + "/top", Script.webAddress(steve.player(), "/top"));
		assertEquals("http://play.example.com:" + settings.webPort() + "/top", Script.webAddress(steve.player(), "top"));
		steve.joined = null;
		assertEquals("Nobody knows with which address Steve joined. Set web-address in config.yml.",
				assertThrows(IllegalStateException.class, () -> Script.webAddress(steve.player(), "/top")).getMessage());
		config.set("web-address", "https://stats.example.com");
		settings.read();
		assertEquals("https://stats.example.com/top", Script.webAddress(steve.player(), "/top"));
	}
}
