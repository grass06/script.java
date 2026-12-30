package dev.scriptjava;

import dev.scriptjava.PackFolder.Pack;
import dev.scriptjava.WebPort.Answer;
import io.netty.handler.codec.http.FullHttpRequest;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.bukkit.entity.Player;

/** What there is to find on the {@link WebPort}, and where. The port is only open when there's something. */
final class WebPages {
	private static final String OWN = "/" + Marks.NAMESPACE + "/";
	private static final String FONT = "monocraft.woff2";
	/** A game can send anything. */
	private static final Pattern NORMAL_NAME = Pattern.compile("[A-Za-z0-9._:-]+");
	/** Like "play.example.com", without a port or anything else. */
	private static final Pattern HOST_ONLY = Pattern.compile("[^:/]+|\\[[^/]*]");
	private static final int CLOSED = -1;

	/** For scripts. Null when the plugin isn't on. */
	static WebPages current;

	private final PackFolder folder;
	private final Websites websites;
	private final Settings settings;
	private final int gamePort;
	private final Consumer<String> log;
	private final WebPort port = new WebPort(this::open);
	/** Which one is open. 0 is the one of the game. */
	private int opened = CLOSED;
	/** Why it isn't open, or null. */
	private String problem;

	WebPages(PackFolder folder, Websites websites, Settings settings, int gamePort, Consumer<String> log) {
		this.folder = folder;
		this.websites = websites;
		this.settings = settings;
		this.gamePort = gamePort;
		this.log = log;
	}

	/** Opens the port when it's needed and closes it when it isn't. Call this when something changed, on the main thread. */
	void update() {
		boolean hasNothing = folder.pack() == null && websites.isEmpty();
		int wanted = hasNothing ? CLOSED : settings.webPort() == gamePort ? 0 : settings.webPort();
		if (wanted == opened) return;
		close();
		problem = null;
		try {
			if (wanted == 0) port.openOnGamePort();
			else if (wanted != CLOSED) port.openOwn(wanted);
			opened = wanted;
		} catch (ReflectiveOperationException e) {
			problem = "The port of the game can't have web pages or the resource pack on this server. Set web-port in config.yml to another port that players can reach.";
		} catch (Exception e) {
			problem = "Can't open the port " + wanted + " (" + Variables.reason(e) + "). Set web-port in config.yml to another one.";
		}
		if (problem != null) log.accept(problem);
	}

	/** Why the port isn't open, or null. */
	String problem() {
		return problem;
	}

	/** The one that's open, or that would be. */
	int usedPort() {
		return settings.webPort() == 0 ? gamePort : settings.webPort();
	}

	void close() {
		port.close();
		opened = CLOSED;
	}

	/**
	 * Where it all is for someone, like "http://play.example.com:25565".
	 *
	 * @param joined the address that they wrote in their list of servers. It may be null
	 * @return null when nobody knows it
	 */
	String address(InetSocketAddress joined) {
		String own = settings.webAddress();
		// Browsers think that it's port 80 when there's none, and nobody means that one here.
		if (!own.isEmpty()) return withStart(own) + (HOST_ONLY.matcher(own).matches() ? ":" + usedPort() : "");
		String host = host(joined);
		return host == null ? null : "http://" + host + ":" + (settings.webPort() == 0 ? joined.getPort() : settings.webPort());
	}

	/**
	 * Only the server without a port, like "play.example.com", for something that has another port.
	 *
	 * @param own what's in the settings, or empty
	 * @param joined the address that someone wrote in their list of servers. It may be null
	 * @return null when nobody knows it
	 */
	static String host(String own, InetSocketAddress joined) {
		if (own.isEmpty()) return host(joined);
		try {
			return URI.create(withStart(own)).getHost();
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private static String withStart(String own) {
		return own.contains("://") ? own : "http://" + own;
	}

	private static String host(InetSocketAddress joined) {
		if (joined == null) return null;
		// Some proxies and mods write more behind it, and so does the game itself since 26.4.
		String host = joined.getHostString().split("[\0?]", 2)[0];
		if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
		if (!NORMAL_NAME.matcher(host).matches()) return null;
		return host.contains(":") ? "[" + host + "]" : host;
	}

	/** The address of a resource pack. It's another one for every pack. */
	String address(InetSocketAddress joined, Pack pack) {
		String start = address(joined);
		return start == null ? null : start + OWN + pack.hash() + ".zip";
	}

	/** The address of a page. */
	String address(Player player, String path) {
		String start = address(player.getVirtualHost());
		if (start == null) throw new IllegalStateException("Nobody knows with which address " + player.getName() + " joined. Set web-address in config.yml.");
		return start + (path.startsWith("/") ? "" : "/") + path;
	}

	private void open(FullHttpRequest request, Consumer<Answer> answer) {
		Pack pack = folder.pack();
		if (pack != null && request.uri().equals(OWN + pack.hash() + ".zip")) {
			answer.accept(new Answer(200, "application/zip", pack.zip()));
		} else if (request.uri().equals(OWN + FONT)) {
			answer.accept(new Answer(200, "font/woff2", font(), true));
		} else {
			Map<String, String> headers = new HashMap<>();
			request.headers().forEach(header -> headers.put(header.getKey(), header.getValue()));
			websites.open(new WebVisit(request.method().name(), request.uri(), headers, request.content().toString(StandardCharsets.UTF_8)), answer);
		}
	}

	private static byte[] font() {
		try (InputStream file = WebPages.class.getResourceAsStream("/web/" + FONT)) {
			return file.readAllBytes();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
