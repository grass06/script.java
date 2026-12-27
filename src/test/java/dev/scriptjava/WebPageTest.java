package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** What a script puts on a page. */
class WebPageTest {
	private static String main(WebPage page) {
		return page.render().replaceFirst("(?s).*<main>\\s*", "").replaceFirst("(?s)\\s*</main>.*", "");
	}

	@Test
	void allKindsOfThings() {
		assertEquals("""
				<h1><span style="color:#FFAA00">Top</span></h1>
				<p>The best &amp; the rest</p>
				<table>
				<tr><td>Steve</td><td class="number">12</td></tr>
				<tr><td><span style="color:#AAAAAA">Alex</span></td><td class="number">0.5</td></tr>
				</table>
				<h2>More</h2>
				<table>
				<tr><td>null</td><td>true</td></tr>
				</table>
				<a class="button" href="/map?x=1&amp;z=2">Map</a>
				<a class="button" href="https://example.com">Forum</a>
				<img src="https://example.com/a.png" alt="">
				<hr>""", main(Script.page("<gold>Top").text("The best & the rest").row("Steve", 12).row("<gray>Alex", 0.5)
				.title("More").row(null, true).link("Map", "/map?x=1&z=2").link("Forum", "https://example.com")
				.picture("https://example.com/a.png").html("<hr>")));
	}

	@Test
	void theTitleIsAlsoInTheTab() {
		String page = Script.page("<gold>Steve's \\<shop>").render();
		assertTrue(page.startsWith("<!doctype html>"), page);
		assertTrue(page.contains("<title>Steve&#39;s &lt;shop&gt;</title>"), page);
		assertTrue(page.contains("const pause = 0;"), page);
		assertFalse(page.contains("{{"), page);
	}

	@Test
	void itCanLoadAgain() {
		assertTrue(Script.page("Live").refresh(100).render().contains("const pause = 5000;"));
		assertTrue(Script.page("Live").refresh(1).render().contains("const pause = 1000;"));
	}

	@Test
	void aScriptCanKeepIt() {
		WebPage page = Script.page("Top").row("Steve", 1);
		assertEquals(page.render(), page.render());
		page.row("Alex", 2);
		assertTrue(main(page).endsWith("""
				<table>
				<tr><td>Steve</td><td class="number">1</td></tr>
				<tr><td>Alex</td><td class="number">2</td></tr>
				</table>"""), main(page));
	}

	@Test
	void cellsCanBeAnything() {
		assertEquals("<tr><td>Steve</td><td class=\"number\">2.5</td><td class=\"number\">3</td><td><span style=\"color:#FF5555\">Red</span></td><td>&lt;3</td></tr>",
				main(Script.page("x").row(FakeSender.player("Steve").player(), 2.5, 3.0, Script.text("<red>Red"), Script.escape("<3"))).lines().skip(2).findFirst().orElseThrow());
	}

	@Test
	void onlyGoodLinks() {
		String message = assertThrows(IllegalArgumentException.class, () -> Script.page("x").link("Click", "javascript:alert(1)")).getMessage();
		assertEquals("'javascript:alert(1)' can't be a link. It has to start with https:// or with /, like /top.", message);
		assertThrows(IllegalArgumentException.class, () -> Script.page("x").link("Click", "example.com"));
		assertThrows(IllegalArgumentException.class, () -> Script.page("x").picture("data:text/html,x"));
		Script.page("x").link("Mail", "mailto:steve@example.com").link("Up", "#top").link("Next", "?page=2");
	}
}
