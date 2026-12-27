package dev.scriptjava;

import io.netty.handler.codec.http.QueryStringDecoder;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Someone who opens a page of a script, or a program that sends something there. */
public final class WebVisit {
	/** When it's not the script's mistake, but the one of who sent it. The message is for them. */
	static final class Nonsense extends RuntimeException {
		Nonsense(String message) {
			super(message);
		}
	}

	private static final String FORM = "application/x-www-form-urlencoded";

	private final String method;
	private final String address;
	private final Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private final String body;
	private final Map<String, String> values = new HashMap<>();

	/** @param address what's behind the name of the server, like "/top?page=2" */
	WebVisit(String method, String address, Map<String, String> headers, String body) {
		this.method = method;
		this.address = address;
		this.headers.putAll(headers);
		this.body = body;
	}

	/**
	 * Reads what's in the address and in a form.
	 *
	 * @return the path, like "player" and "Steve" for "/player/Steve"
	 * @throws IllegalArgumentException when nobody can read it
	 */
	List<String> read() {
		if (header("Content-Type") != null && header("Content-Type").startsWith(FORM)) {
			try {
				keep(new QueryStringDecoder(body, false));
			} catch (IllegalArgumentException e) {
				// For curl everything is a form, also JSON.
			}
		}
		QueryStringDecoder parts = new QueryStringDecoder(address);
		keep(parts);
		// Only behind the ? a + is a space.
		return Websites.partsOf(parts.rawPath()).stream().map(part -> URLDecoder.decode(part.replace("+", "%2B"), StandardCharsets.UTF_8)).toList();
	}

	private void keep(QueryStringDecoder parts) {
		parts.parameters().forEach((name, all) -> values.put(name, all.getFirst()));
	}

	/** Those win from others with the same name. */
	void keep(Map<String, String> partsOfPath) {
		values.putAll(partsOfPath);
	}

	/**
	 * A part of the address, or of a form. For a page at {@code "/player/<name>"} there's {@code get("name")}, and for someone
	 * who opens {@code /top?page=2} there's {@code get("page")}. Null when it isn't there.
	 */
	public String get(String name) {
		return values.get(name);
	}

	/** The text that a program sends. Empty when it sends nothing. */
	public String body() {
		return body;
	}

	/**
	 * The JSON that a program sends as the type you say, like a record: {@code Vote vote = visit.body(Vote.class)} with {@code
	 * record Vote(String player) {}}. When it's something else, the program gets an error, and the rest of the code doesn't run.
	 */
	public <T> T body(Class<T> type) {
		T value;
		try {
			value = Web.read(body, type, "What you sent");
		} catch (RuntimeException e) {
			throw new Nonsense(String.valueOf(e.getMessage()));
		}
		if (value == null) throw new Nonsense("You have to send JSON.");
		return value;
	}

	/** What programs say about themselves, like a secret key: {@code visit.header("Authorization")}. Null when it isn't there. */
	public String header(String name) {
		return headers.get(name);
	}

	/** {@code "GET"} for someone who looks at it, and {@code "POST"} for a form or a program that sends something. */
	public String method() {
		return method;
	}
}
