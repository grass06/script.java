package dev.scriptjava;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Finds the address of the server as numbers, like 203.0.113.7. Many hosts tell browsers that every page with their name has an official
 * certificate (that's called HSTS), and then nobody can open one with a certificate that we made. With the numbers it works.
 */
final class ServerAddress {
	/** Knows where names lead. */
	interface Names {
		InetAddress[] find(String name) throws UnknownHostException;
	}

	/** Tells everyone who asks from which address they come. */
	static final String WEBSITE = "https://checkip.amazonaws.com";
	private static final Duration TIME = Duration.ofSeconds(5);
	private static final Pattern NUMBERS = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

	private final Names names;
	private final URI website;

	/** @param website what tells us our own address, for when nobody else knows it */
	ServerAddress(Names names, String website) {
		this.names = names;
		this.website = URI.create(website);
	}

	/**
	 * This can take a few seconds, so it isn't for the main thread.
	 *
	 * @param name how someone reaches the server, or null when nobody knows that
	 * @return the name again when it has no numbers that work for everyone, and null when there's nothing at all
	 */
	String numbers(String name) {
		if (name == null) return own();
		try {
			for (InetAddress each : names.find(name)) {
				if (each instanceof Inet4Address && !each.isLoopbackAddress() && !each.isSiteLocalAddress() && !each.isLinkLocalAddress()) return each.getHostAddress();
			}
		} catch (UnknownHostException e) {
			// Someone joined with it, so it works for them.
		}
		return name;
	}

	private String own() {
		try {
			String answer = Web.text(Web.to(website).timeout(TIME).build()).strip();
			return NUMBERS.matcher(answer).matches() ? answer : null;
		} catch (WebException e) {
			return null;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		}
	}
}
