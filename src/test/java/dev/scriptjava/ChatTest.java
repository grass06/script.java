package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.Style;
import org.bukkit.event.EventPriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** How the chat looks. */
class ChatTest extends RunningScriptTest {
	private final FakeSender steve = FakeSender.player("Steve");
	private final FakeSender alex = FakeSender.player("Alex", "chat.colors");

	@AfterEach
	void close() {
		runtime.close();
	}

	private Component said(FakeSender who, Component message) {
		AsyncChatEvent event = new AsyncChatEvent(true, who.player(), Set.of(), ChatRenderer.defaultRenderer(), message, message, null);
		platform.fire(event);
		return render(event);
	}

	private static Component render(AsyncChatEvent event) {
		return event.renderer().render(event.getPlayer(), Component.text(event.getPlayer().getName()), event.message(), Audience.empty()).compact();
	}

	private Component said(FakeSender who, String message) {
		return said(who, Component.text(message));
	}

	/** What the game itself shows. */
	private static Component usual(String who, String message) {
		return Component.translatable("chat.type.text", Component.text(who), Component.text(message));
	}

	private static Component look(String text) {
		return Script.text(text).compact();
	}

	@Test
	void itLooksLikeTheScriptSays() throws Throwable {
		start(script -> {
			script.placeholder("rank", player -> "<gold>[" + player.getName().length() + "] ");
			script.chatFormat((player, message) -> "%script_rank%<gray>" + player.getName() + ": <white>" + message + " <gray>!");
		});
		assertEquals(look("<gold>[5] <gray>Steve: <white>hello <gray>!"), said(steve, "hello"));
		assertEquals(look("<gold>[4] <gray>Alex: <white>hi <gray>!"), said(alex, "hi"));
		assertEquals(List.of("the look of the chat"), runtime.parts().get("Also"));
		runtime.close();
		assertEquals(usual("Steve", "hello"), said(steve, "hello"));
	}

	@Test
	void whatPlayersWriteShowsAsTyped() throws Throwable {
		start(script -> {
			script.placeholder("secret", () -> "1234");
			script.chatFormat((player, message) -> "<green>" + message);
		});
		for (String text : List.of("<red>hi</red>", "</green>a", "<click:run_command:'/op Steve'>click", "%script_secret%", "&chi", "a \\ b \\<red> < c", "100%")) {
			assertEquals(text, Script.plain(said(steve, text)));
			assertEquals(look("<green>" + Script.escape(text)), said(steve, text));
		}
	}

	/** Some words and how they look. */
	private record Part(String words, Style style) {}

	/** Two components can look the same when their parts are in each other in another way. */
	private static List<Part> seen(Component text) {
		List<Part> parts = new ArrayList<>();
		add(text, Style.empty(), parts);
		return parts;
	}

	private static void add(Component text, Style around, List<Part> parts) {
		Style style = around.merge(text.style());
		String words = ((TextComponent) text).content();
		if (!parts.isEmpty() && parts.getLast().style().equals(style)) words = parts.removeLast().words() + words;
		if (!words.isEmpty()) parts.add(new Part(words, style));
		text.children().forEach(child -> add(child, style, parts));
	}

	private void assertLook(String expected, Component said) {
		assertEquals(seen(Script.text(expected)), seen(said));
	}

	@Test
	void someCanWriteInColor() throws Throwable {
		start(script -> script.chatFormat((_, message) -> "<gray>" + message + " .").colors("chat.colors"));
		assertLook("<gray><red>hi</red> .", said(alex, "<red>hi"));
		assertLook("<gray><red>hi</red> .", said(alex, "&chi"));
		assertLook("<gray>a <#4DCDA4><bold>b</bold></#4DCDA4><green>c</green> .", said(alex, "a &#4DCDA4&lb&ac"));
		assertLook("<gray><rainbow>all of them</rainbow> .", said(alex, "<rainbow>all of them"));
		assertLook("<gray><red>\\<click:run_command:'/op Alex'>hi</red> .", said(alex, "<red><click:run_command:'/op Alex'>hi"));
		assertLook("<gray>\\<hover:show_text:hi>hi, Q&A .", said(alex, "<hover:show_text:hi>hi, Q&A"));
		assertLook("<gray>\\<red>hi &c .", said(steve, "<red>hi &c"));
		// Another plugin made a link.
		Component link = Component.text("link").clickEvent(ClickEvent.openUrl("https://example.com/?a=1&b=2"));
		assertLook("<gray><red>a <click:open_url:'https://example.com/?a=1&b=2'>link</click></red> .", said(alex, Component.text("<red>a ").append(link)));
	}

	@Test
	void nothingLeavesItAsItIs() throws Throwable {
		start(script -> script.chatFormat((player, message) -> message.equals("oops") ? "" + 1 / 0 : player.isOp() ? "<red>" + message : null));
		assertEquals(usual("Steve", "hello"), said(steve, "hello"));
		assertEquals(usual("Steve", "oops"), said(steve, "oops"));
		assertEquals(List.of("Error in Test.java (chatFormat): ArithmeticException: / by zero"), platform.logged());
		steve.op = true;
		assertEquals(look("<red>hello"), said(steve, "hello"));
	}

	@Test
	void theLastScriptCounts() throws Throwable {
		start(script -> script.chatFormat((_, message) -> "first " + message));
		ScriptRuntime other = runtime(null);
		start(other, script -> script.chatFormat((_, message) -> message.equals("skip") ? null : "second " + message));
		assertEquals("second hi", Script.plain(said(steve, "hi")));
		assertEquals("first skip", Script.plain(said(steve, "skip")));
		other.close();
		assertEquals("first hi", Script.plain(said(steve, "hi")));
	}

	@Test
	void theCodeRunsOnceWhenTheEventIsOver() throws Throwable {
		start(script -> {
			script.chatFormat((_, message) -> {
				heard.add(message);
				return "> " + message;
			});
			script.on(AsyncChatEvent.class, EventPriority.HIGHEST, event -> event.message(Component.text(Script.plain(event.message()).replace(":)", "☺"))));
		});
		Component message = Component.text("hi :)");
		AsyncChatEvent event = new AsyncChatEvent(true, steve.player(), Set.of(), ChatRenderer.defaultRenderer(), message, message, null);
		platform.fire(event);
		assertEquals(List.of(), heard);
		assertEquals("> hi ☺", Script.plain(render(event)));
		render(event);
		assertEquals(List.of("hi ☺"), heard);
	}
}
