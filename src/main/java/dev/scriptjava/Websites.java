package dev.scriptjava;

import dev.scriptjava.WebPort.Answer;
import dev.scriptjava.internal.PlainData;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;

/** The pages that scripts make. Their code runs on the main thread, but the game always goes first. */
final class Websites {
	private static final Answer NOTHING = Answer.text(404, "There's nothing here.");
	private static final Answer MISTAKE = Answer.text(500, "This page has an error. The console of the server says more.");
	private static final Answer FULL = Answer.text(503, "Too many people want to see something right now. Try it again.");
	private static final Answer UNREADABLE = Answer.text(400, "Nobody can read this address.");
	private static final int MOST_WAITING = 100;
	/** So much of a tick is for pages. */
	private static final long MOST_NANOS = TimeUnit.MILLISECONDS.toNanos(5);

	private static final String NAME = "<\\w+>";
	private static final Pattern PATH = Pattern.compile("/|(/([\\p{L}\\p{N}._~@+-]+|" + NAME + "))+/?");
	private static final Pattern WHOLE_PAGE = Pattern.compile("(?i)\\s*<(!doctype|html)\\b[\\s\\S]*");

	/** @param parts what's between the slashes */
	private record Page(ScriptRuntime script, String path, List<String> parts, WebsiteCallback code) {
		/** When an address fits two pages, the one with fewer names is meant. */
		static final Comparator<Page> ORDER = Comparator.comparing(page ->
				page.parts.stream().map(part -> part.matches(NAME) ? "1" : "0").collect(Collectors.joining()));

		/** Two pages with the same one are at the same addresses. */
		String shape() {
			return path.toLowerCase(Locale.ROOT).replaceAll(NAME, "<>");
		}

		/** What the names in the path are at this address. Null when it's the address of something else. */
		Map<String, String> match(List<String> address) {
			if (address.size() != parts.size()) return null;
			Map<String, String> names = new HashMap<>();
			for (int i = 0; i < parts.size(); i++) {
				String part = parts.get(i);
				if (part.matches(NAME)) names.put(part.substring(1, part.length() - 1), address.get(i));
				else if (!part.equalsIgnoreCase(address.get(i))) return null;
			}
			return names;
		}
	}

	private record Visitor(WebVisit visit, List<String> address, Consumer<Answer> answer) {}

	/** What a script gave back, when it still has to be written. */
	private record Json(Object data) {}

	private final Platform platform;
	/** The threads of the network look at it too, so each change makes a new list. */
	private volatile List<Page> pages = List.of();
	private Runnable whenChanged = () -> {};
	/** Hold its lock. */
	private final Queue<Visitor> waiting = new ArrayDeque<>();
	/** Whether the main thread will look at them. */
	private boolean works;

	Websites(Platform platform) {
		this.platform = platform;
	}

	/** @param code runs each time after there's a new page or one less */
	void whenChanged(Runnable code) {
		whenChanged = code;
	}

	boolean isEmpty() {
		return pages.isEmpty();
	}

	void add(ScriptRuntime script, String path, WebsiteCallback code) {
		if (!PATH.matcher(path).matches()) {
			throw new IllegalArgumentException("'" + path + "' can't be the path of a page. It starts with a /, like \"/top\" or \"/player/<name>\".");
		}
		String clean = path.length() > 1 ? path.replaceFirst("/$", "") : path;
		Page added = new Page(script, clean, partsOf(clean), code);
		for (Page other : pages) {
			if (other.shape().equals(added.shape())) {
				throw new IllegalStateException("There's a page at " + other.path + " already, from the script " + other.script.name() + ".");
			}
		}
		change(Stream.concat(pages.stream(), Stream.of(added)));
	}

	static List<String> partsOf(String path) {
		return Stream.of(path.split("/")).filter(part -> !part.isEmpty()).toList();
	}

	void removeAll(ScriptRuntime script) {
		change(pages.stream().filter(page -> page.script != script));
	}

	private void change(Stream<Page> now) {
		pages = now.sorted(Page.ORDER).toList();
		whenChanged.run();
	}

	/** Where the pages of a script are. */
	List<String> of(ScriptRuntime script) {
		return pages.stream().filter(page -> page.script == script).map(Page::path).sorted().toList();
	}

	/** Runs on a thread of the network. */
	void open(WebVisit visit, Consumer<Answer> answer) {
		List<String> address;
		try {
			address = visit.read();
		} catch (IllegalArgumentException e) {
			answer.accept(UNREADABLE);
			return;
		}
		// Many programs just try addresses, and the main thread has better things to do.
		if (pages.stream().allMatch(page -> page.match(address) == null)) {
			answer.accept(NOTHING);
			return;
		}
		synchronized (waiting) {
			if (waiting.size() < MOST_WAITING) {
				waiting.add(new Visitor(visit, address, answer));
				if (works) return;
				works = true;
				platform.runSync(this::work);
				return;
			}
		}
		answer.accept(FULL);
	}

	private void work() {
		long end = System.nanoTime() + MOST_NANOS;
		for (Visitor next = next(); next != null; next = next()) {
			show(next);
			if (System.nanoTime() < end) continue;
			platform.runLater(1, this::work);
			return;
		}
	}

	private Visitor next() {
		synchronized (waiting) {
			works = !waiting.isEmpty();
			return waiting.poll();
		}
	}

	private void show(Visitor visitor) {
		// Scripts can be gone since then, or new.
		for (Page page : pages) {
			Map<String, String> names = page.match(visitor.address);
			if (names == null) continue;
			visitor.visit.keep(names);
			show(page, visitor);
			return;
		}
		visitor.answer.accept(NOTHING);
	}

	private static void show(Page page, Visitor visitor) {
		String where = "website " + page.path;
		Object[] result = {MISTAKE};
		page.script.run(where, () -> {
			try {
				result[0] = answer(page.code.show(visitor.visit));
			} catch (WebVisit.Nonsense e) {
				result[0] = Answer.text(400, e.getMessage());
			}
		});
		if (!(result[0] instanceof Json json)) {
			visitor.answer.accept((Answer) result[0]);
			return;
		}
		// A big list takes a while.
		Thread.ofVirtual().start(() -> {
			try {
				visitor.answer.accept(answer("application/json", Web.json(json.data)));
			} catch (RuntimeException e) {
				page.script.report(where, e);
				visitor.answer.accept(MISTAKE);
			}
		});
	}

	/** @return an {@link Answer} or {@link Json}. It doesn't change any more, whatever the script does next */
	private static Object answer(Object result) {
		return switch (result) {
			case null -> NOTHING;
			case WebPage page -> answer("text/html; charset=utf-8", page.render());
			case String text when WHOLE_PAGE.matcher(text).matches() -> answer("text/html; charset=utf-8", text);
			case String text -> Answer.text(200, text);
			case Component text -> Answer.text(200, Script.plain(text));
			default -> {
				try {
					yield new Json(PlainData.of(result, ""));
				} catch (IllegalArgumentException e) {
					throw new IllegalArgumentException(result.getClass().getSimpleName()
							+ " can't be a web page. Give back page(...), text, or a record, a list or a map.");
				}
			}
		};
	}

	private static Answer answer(String type, String text) {
		return new Answer(200, type, text.getBytes(StandardCharsets.UTF_8));
	}
}
