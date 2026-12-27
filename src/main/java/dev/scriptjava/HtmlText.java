package dev.scriptjava;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.format.TextDecoration.State;

/** Text with MiniMessage colors for a browser. */
final class HtmlText {
	/** Addresses that only lead somewhere. Others can run code. */
	private static final Pattern LINK = Pattern.compile("(?is)(https?://|mailto:|[/?#]).*");
	/** Nothing here has a meaning. A page can have thousands of these. */
	private static final Pattern SIMPLE = Pattern.compile("[^<\\\\%§]*");

	private HtmlText() {}

	static String of(String text) {
		return SIMPLE.matcher(text).matches() ? words(text) : of(read(text));
	}

	/** With the placeholders that need no player. */
	static Component read(String text) {
		return Script.textFor(Audience.empty(), text);
	}

	static String of(Component text) {
		StringBuilder html = new StringBuilder();
		add(text, html);
		return html.toString();
	}

	private static void add(Component part, StringBuilder html) {
		StringBuilder attributes = new StringBuilder();
		String link = link(part.clickEvent());
		if (link != null) attributes.append(" href=\"").append(escape(link)).append('"');
		String look = look(part.style());
		if (!look.isEmpty()) attributes.append(" style=\"").append(look).append('"');
		if (part.hoverEvent() != null && part.hoverEvent().value() instanceof Component shown) {
			attributes.append(" title=\"").append(escape(Script.plain(shown))).append('"');
		}
		String tag = attributes.isEmpty() ? null : link == null ? "span" : "a";
		if (tag != null) html.append('<').append(tag).append(attributes).append('>');
		html.append(words(part instanceof TextComponent text ? text.content() : Script.plain(part.children(List.of()))));
		part.children().forEach(child -> add(child, html));
		if (tag != null) html.append("</").append(tag).append('>');
	}

	/** Null when it does something else, or nothing. */
	private static String link(ClickEvent<?> click) {
		if (click == null || click.action() != ClickEvent.Action.OPEN_URL) return null;
		String address = ((ClickEvent.Payload.Text) click.payload()).value();
		return isLink(address) ? address : null;
	}

	static boolean isLink(String address) {
		return LINK.matcher(address).matches();
	}

	private static String look(Style style) {
		List<String> looks = new ArrayList<>();
		if (style.color() != null) looks.add("color:" + style.color().asHexString());
		State bold = style.decoration(TextDecoration.BOLD);
		if (bold != State.NOT_SET) looks.add("font-weight:" + (bold == State.TRUE ? "bold" : "normal"));
		State italic = style.decoration(TextDecoration.ITALIC);
		if (italic != State.NOT_SET) looks.add("font-style:" + (italic == State.TRUE ? "italic" : "normal"));
		List<String> lines = new ArrayList<>();
		if (style.hasDecoration(TextDecoration.UNDERLINED)) lines.add("underline");
		if (style.hasDecoration(TextDecoration.STRIKETHROUGH)) lines.add("line-through");
		if (!lines.isEmpty()) looks.add("text-decoration:" + String.join(" ", lines));
		return String.join(";", looks);
	}

	private static String words(String text) {
		return escape(text).replace("\n", "<br>");
	}

	/** Shows it like it is, also between quotes. */
	static String escape(String text) {
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
	}
}
