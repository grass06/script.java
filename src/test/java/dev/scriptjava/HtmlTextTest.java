package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Text of the game in a browser. */
class HtmlTextTest {
	private static String html(String text) {
		return HtmlText.of(text);
	}

	@Test
	void coloursAndStyles() {
		assertEquals("Hi", html("Hi"));
		assertEquals("<span style=\"color:#FFAA00\">Gold</span>", html("<gold>Gold"));
		assertEquals("<span style=\"color:#4DCDA4\">a<span style=\"color:#FF5555\">b</span>c</span>", html("<#4DCDA4>a<red>b</red>c"));
		assertEquals("<span style=\"font-weight:bold;font-style:italic\">x</span>", html("<b><i>x"));
		assertEquals("<span style=\"text-decoration:underline line-through\">x</span>", html("<u><st>x"));
		assertEquals("<span style=\"font-weight:bold\">a<span style=\"font-weight:normal\">b</span></span>", html("<b>a<!b>b"));
		assertEquals("one<br>two<br>three", html("one<newline>two\nthree"));
	}

	@Test
	void nothingBecomesATag() {
		assertEquals("&lt;script&gt;alert(&#39;1&#39;)&lt;/script&gt; &amp; &quot;more&quot;", html("<script>alert('1')</script> & \"more\""));
		assertEquals("&lt;red&gt; 100%", html(Script.escape("<red> 100%")));
		assertEquals("&lt;img src=x onerror=alert(1)&gt;", html(Script.escape("<img src=x onerror=alert(1)>")));
	}

	@Test
	void links() {
		assertEquals("<a href=\"https://example.com/?a=1&amp;b=2\">x</a>", html("<click:open_url:'https://example.com/?a=1&b=2'>x</click>"));
		assertEquals("<a href=\"/player/Steve\" style=\"color:#55FFFF\">Steve</a>", html("<click:open_url:/player/Steve><aqua>Steve</click>"));
		assertEquals("x", html("<click:open_url:'javascript:alert(1)'>x</click>"));
		assertEquals("x", html("<click:run_command:'/op Steve'>x</click>"));
		assertEquals("<span title=\"More &quot;here&quot;\">x</span>", html("<hover:show_text:'<red>More \"here\"'>x</hover>"));
	}
}
