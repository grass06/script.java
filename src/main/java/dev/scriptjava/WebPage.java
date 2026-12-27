package dev.scriptjava;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import org.bukkit.OfflinePlayer;

/**
 * A page that browsers show, for {@link Script#website}. What a script adds is below each other in that order. All texts can
 * have MiniMessage colours.
 */
public final class WebPage {
	/** Reading it takes a moment, so it's only there when there's a page. */
	private static final class Template {
		static final String TEXT = read();

		private static String read() {
			try (InputStream file = WebPage.class.getResourceAsStream("/web/page.html")) {
				return new String(file.readAllBytes(), StandardCharsets.UTF_8).replace("\r", "");
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
	}

	private static final Pattern PLACE = Pattern.compile("\\{\\{(\\w+)}}");

	private final String title;
	private final StringBuilder content = new StringBuilder();
	private boolean inTable;
	private long refresh;

	WebPage(String title) {
		// The one of the tab has no colors.
		this.title = HtmlText.escape(Script.plain(HtmlText.read(title)));
		add("<h1>" + HtmlText.of(title) + "</h1>");
	}

	/** A smaller title for what comes next. */
	public WebPage title(String text) {
		return add("<h2>" + HtmlText.of(text) + "</h2>");
	}

	/** Some text. {@code <newline>} starts a new line in it. */
	public WebPage text(String text) {
		return add("<p>" + HtmlText.of(text) + "</p>");
	}

	/**
	 * A row of a table: {@code row("Steve", 12)}. Rows below each other are one table. Numbers are on the right, and players
	 * become their name.
	 */
	public WebPage row(Object... cells) {
		StringBuilder row = new StringBuilder("<tr>");
		for (Object cell : cells) {
			row.append(cell instanceof Number ? "<td class=\"number\">" : "<td>").append(html(cell)).append("</td>");
		}
		if (!inTable) content.append("<table>\n");
		inTable = true;
		content.append(row).append("</tr>\n");
		return this;
	}

	private static String html(Object cell) {
		return switch (cell) {
			case Double number -> Plural.number(number);
			case Float number -> Plural.number(number);
			case Component text -> HtmlText.of(text);
			case OfflinePlayer player -> HtmlText.escape(String.valueOf(player.getName()));
			case null, default -> HtmlText.of(String.valueOf(cell));
		};
	}

	/** A button that opens another page, like {@code "/top"} or {@code "https://example.com"}. */
	public WebPage link(String text, String address) {
		return add("<a class=\"button\" href=\"" + checked(address, "a link") + "\">" + HtmlText.of(text) + "</a>");
	}

	/** A picture from the web. */
	public WebPage picture(String address) {
		return add("<img src=\"" + checked(address, "a picture") + "\" alt=\"\">");
	}

	private static String checked(String address, String what) {
		if (HtmlText.isLink(address)) return HtmlText.escape(address);
		throw new IllegalArgumentException("'" + address + "' can't be " + what + ". It has to start with https:// or with /, like /top.");
	}

	/** Shows what's new again and again, while someone looks at it: {@code refresh(seconds(5))}. */
	public WebPage refresh(long ticks) {
		refresh = Math.max(20, ticks);
		return this;
	}

	/** Your own HTML. Never put something in here that players wrote, because it can run code in the browser of others. */
	public WebPage html(String html) {
		return add(html);
	}

	private WebPage add(String html) {
		if (inTable) content.append("</table>\n");
		inTable = false;
		content.append(html).append('\n');
		return this;
	}

	/** A script can keep a page and show it again, so this doesn't change it. */
	String render() {
		return PLACE.matcher(Template.TEXT).replaceAll(place -> Matcher.quoteReplacement(switch (place.group(1)) {
			case "title" -> title;
			case "content" -> content + (inTable ? "</table>" : "");
			case "refresh" -> String.valueOf(refresh * 50);
			default -> throw new IllegalStateException(place.group());
		}));
	}
}
