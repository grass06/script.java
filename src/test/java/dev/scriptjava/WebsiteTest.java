package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.scriptjava.WebPort.Answer;
import dev.scriptjava.internal.ScriptClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** Pages of scripts. */
class WebsiteTest extends RunningScriptTest {
	private record Online(int players, List<String> names) {}

	private final List<Object> changes = new ArrayList<>();

	private static String text(Answer answer) {
		return answer.status() + " " + answer.type() + " " + new String(answer.content(), StandardCharsets.UTF_8);
	}

	/** The server gets it on another thread. */
	private CompletableFuture<Answer> ask(WebVisit visit) throws InterruptedException {
		CompletableFuture<Answer> answer = new CompletableFuture<>();
		Thread.ofVirtual().start(() -> platform.websites().open(visit, answer::complete)).join();
		return answer;
	}

	private String send(WebVisit visit) throws InterruptedException {
		CompletableFuture<Answer> answer = ask(visit);
		tickUntil(answer::isDone);
		return text(answer.join());
	}

	private String open(String address) throws InterruptedException {
		return send(new WebVisit("GET", address, Map.of(), ""));
	}

	@Test
	void whatComesBackIsWhatTheySee() throws Throwable {
		start(script -> {
			script.website("/", _ -> "Hello <b>you</b>");
			script.website("/top", _ -> Script.page("Top").text("Hi"));
			script.website("/own", _ -> "\n<!DOCTYPE html><p>Hi");
			script.website("/api/online", _ -> new Online(2, List.of("Alex", "Steve")));
			script.website("/api/list", _ -> List.of(1, "two"));
			script.website("/api/map", _ -> Map.of("tps", 20.0));
			script.website("/nothing", _ -> null);
		});
		assertEquals("200 text/plain; charset=utf-8 Hello <b>you</b>", open("/"));
		assertTrue(open("/top").startsWith("200 text/html; charset=utf-8 <!doctype html>"), open("/top"));
		assertTrue(open("/top").contains("<h1>Top</h1>\n<p>Hi</p>"), open("/top"));
		assertEquals("200 text/html; charset=utf-8 \n<!DOCTYPE html><p>Hi", open("/own"));
		assertEquals("200 application/json {\"players\":2,\"names\":[\"Alex\",\"Steve\"]}", open("/api/online"));
		assertEquals("200 application/json [1,\"two\"]", open("/api/list"));
		assertEquals("200 application/json {\"tps\":20.0}", open("/api/map"));
		assertEquals("404 text/plain; charset=utf-8 There's nothing here.", open("/nothing"));
		assertEquals("404 text/plain; charset=utf-8 There's nothing here.", open("/other"));
		assertEquals("404 text/plain; charset=utf-8 There's nothing here.", open("/top/more"));
	}

	@Test
	void namesInTheAddress() throws Throwable {
		start(script -> {
			script.website("/player/<name>", visit -> "player " + visit.get("name") + " " + visit.get("page"));
			script.website("/player/top", _ -> "the best");
			script.website("/<first>/and/<second>", visit -> visit.get("first") + visit.get("second") + visit.get("third"));
		});
		assertTrue(open("/player/Steve").endsWith(" player Steve null"));
		assertTrue(open("/player/Steve/?page=2").endsWith(" player Steve 2"));
		assertTrue(open("/player/Mr%20X?name=Alex&page=a%26b+c").endsWith(" player Mr X a&b c"));
		assertTrue(open("/player/top").endsWith(" the best"));
		assertTrue(open("/a/and/b?third=c").endsWith(" abc"));
		assertTrue(open("/player/").startsWith("404"));
		assertTrue(open("/player/%zz").startsWith("400"), open("/player/%zz"));
	}

	@Test
	void programsCanSendThings() throws Throwable {
		start(script -> script.website("/vote", visit -> {
			if (!"secret".equals(visit.header("authorization"))) return null;
			if (visit.body().startsWith("{")) return visit.method() + " " + visit.body(Online.class).names();
			return visit.method() + " " + visit.body() + " " + visit.get("who");
		}));
		assertTrue(open("/vote").startsWith("404"));
		Map<String, String> headers = Map.of("Authorization", "secret");
		assertTrue(send(new WebVisit("POST", "/vote", headers, "{\"names\":[\"Steve\"]}")).endsWith(" POST [Steve]"));
		assertTrue(send(new WebVisit("GET", "/vote", headers, "")).endsWith(" GET  null"));
		assertTrue(send(new WebVisit("POST", "/vote", headers, "who=Steve")).endsWith(" POST who=Steve null"));
		Map<String, String> form = Map.of("Authorization", "secret", "Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
		assertTrue(send(new WebVisit("POST", "/vote", form, "who=Mr+X")).endsWith(" POST who=Mr+X Mr X"));
		// That's what curl calls everything.
		assertTrue(send(new WebVisit("POST", "/vote", form, "{\"names\":[\"100% Steve\"]}")).endsWith(" POST [100% Steve]"));
	}

	@Test
	void mistakesAreInTheConsole() throws Throwable {
		start(script -> {
			script.website("/broken", _ -> {
				throw new IllegalStateException("no coins");
			});
			script.website("/wrong", _ -> new Object());
			script.website("/json", visit -> visit.body(Online.class));
		});
		String sorry = "500 text/plain; charset=utf-8 This page has an error. The console of the server says more.";
		assertEquals(sorry, open("/broken"));
		assertTrue(platform.logged().getFirst().startsWith("Error in Test.java (website /broken): IllegalStateException: no coins"), platform.logged().toString());
		platform.logs.clear();
		assertEquals(sorry, open("/wrong"));
		assertTrue(platform.logged().toString().contains("Object can't be a web page. Give back page(...), text, or a record, a list or a map."), platform.logged().toString());

		// This isn't a mistake of the script.
		platform.logs.clear();
		String wrong = "400 text/plain; charset=utf-8 ";
		assertEquals(wrong + "What you sent isn't JSON. It starts with nonsense", send(new WebVisit("POST", "/json", Map.of(), "nonsense")));
		assertEquals(wrong + "What you sent holds text, not a number.", send(new WebVisit("POST", "/json", Map.of(), "{\"players\":\"many\"}")));
		assertEquals(wrong + "You have to send JSON.", open("/json"));
		assertEquals(List.of(), platform.logged());
	}

	@Test
	void theyGoAwayWithTheScript() throws Throwable {
		platform.websites().whenChanged(() -> changes.add(platform.websites().isEmpty()));
		start(script -> script.website("/top", _ -> "one"));
		assertEquals(List.of(false), changes);
		assertTrue(open("/top").endsWith(" one"));
		assertEquals(List.of("/top"), runtime.parts().get("Web pages"));
		CompletableFuture<Answer> tooLate = ask(new WebVisit("GET", "/top", Map.of(), ""));
		runtime.close();
		assertEquals(List.of(false, true), changes);
		tickUntil(tooLate::isDone);
		assertEquals(404, tooLate.join().status());
		assertTrue(open("/top").startsWith("404"));

		ScriptRuntime next = runtime(new ScriptClassLoader(Map.of(), getClass().getClassLoader()));
		start(next, script -> script.website("/top", _ -> "two"));
		assertTrue(open("/top").endsWith(" two"));
		next.close();
	}

	@Test
	void everyPathIsOnlyThereOnce() throws Throwable {
		TestScript script = start(it -> it.website("/top/", _ -> "one"));
		assertEquals("There's a page at /top already, from the script Test.",
				assertThrows(IllegalStateException.class, () -> script.website("/Top", _ -> "two")).getMessage());
		assertEquals("'top' can't be the path of a page. It starts with a /, like \"/top\" or \"/player/<name>\".",
				assertThrows(IllegalArgumentException.class, () -> script.website("top", _ -> "x")).getMessage());
		for (String wrong : List.of("/my page", "/a?b=c", "/<a b>", "/<a", "https://example.com/")) {
			assertThrows(IllegalArgumentException.class, () -> script.website(wrong, _ -> "x"), wrong);
		}
	}

	@Test
	void theGameGoesFirst() throws Throwable {
		start(script -> script.website("/slow", _ -> {
			Thread.sleep(6);
			return "done";
		}));
		List<CompletableFuture<Answer>> answers = new ArrayList<>();
		for (int i = 0; i < 3; i++) answers.add(ask(new WebVisit("GET", "/slow", Map.of(), "")));
		for (int i = 0; i < 3; i++) {
			platform.tick(1);
			assertEquals("200 text/plain; charset=utf-8 done", text(answers.get(i).get()));
			for (int j = i + 1; j < 3; j++) assertFalse(answers.get(j).isDone());
		}
	}

	@Test
	void notEveryoneFitsIn() throws Throwable {
		start(script -> script.website("/top", _ -> "done"));
		List<CompletableFuture<Answer>> answers = new ArrayList<>();
		for (int i = 0; i < 101; i++) answers.add(ask(new WebVisit("GET", "/top", Map.of(), "")));
		assertEquals("503 text/plain; charset=utf-8 Too many people want to see something right now. Try it again.", text(answers.getLast().get()));
		for (CompletableFuture<Answer> answer : answers.subList(0, 100)) {
			tickUntil(answer::isDone);
			assertEquals(200, answer.join().status());
		}
	}
}
