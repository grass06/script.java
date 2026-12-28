package dev.scriptjava.internal;

import java.util.ArrayList;
import java.util.List;

/**
 * Code without what's in its texts and comments, to look for brackets and words. Everything else is at the same place as in
 * the file.
 */
final class BareCode {
	private static final int TAB_SIZE = 4;
	private static final int LONGEST_EXPRESSION = 40;

	private final String text;
	private final String code;

	BareCode(String text) {
		this.text = text;
		StringBuilder bare = new StringBuilder(text);
		for (int i = 0; i < text.length(); i++) {
			int end = endOfTextOrComment(text, i);
			if (end == i) continue;
			// The quotes stay, because there's something between them.
			boolean isComment = text.charAt(i) == '/';
			for (int j = isComment ? i : i + 1; j < (isComment ? end : end - 1); j++) {
				if (text.charAt(j) != '\n' && text.charAt(j) != '\r') bare.setCharAt(j, ' ');
			}
			i = end - 1;
		}
		code = bare.toString();
	}

	/** Where the text or the comment ends that starts here. The same place when none does. */
	private static int endOfTextOrComment(String text, int start) {
		if (text.startsWith("//", start)) return endOfLine(text, start);
		if (text.startsWith("/*", start)) return after("*/", text, start + 2);
		char quote = text.charAt(start);
		if (quote != '"' && quote != '\'') return start;
		boolean isBlock = text.startsWith("\"\"\"", start);
		for (int i = start + (isBlock ? 3 : 1); i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '\\') i++;
			else if (isBlock && text.startsWith("\"\"\"", i)) return i + 3;
			else if (!isBlock && c == quote) return i + 1;
			// It's never closed. What's in the next line is code again.
			else if (!isBlock && (c == '\n' || c == '\r')) return i;
		}
		return text.length();
	}

	private static int endOfLine(String text, int from) {
		int i = from;
		while (i < text.length() && text.charAt(i) != '\n' && text.charAt(i) != '\r') i++;
		return i;
	}

	private static int after(String what, String text, int from) {
		int start = text.indexOf(what, from);
		return start < 0 ? text.length() : start + what.length();
	}

	/** With spaces where the texts and comments were. */
	String code() {
		return code;
	}

	/** Null characters are outside of the file. */
	char charAt(int at) {
		return at >= 0 && at < code.length() ? code.charAt(at) : 0;
	}

	/** Where the last thing before this is that isn't a space, or -1. */
	int before(int at) {
		int i = Math.min(at, code.length()) - 1;
		while (i >= 0 && Character.isWhitespace(code.charAt(i))) i--;
		return i;
	}

	/** Where the first thing is from here on that isn't a space. */
	int from(int at) {
		int i = at;
		while (i < code.length() && Character.isWhitespace(code.charAt(i))) i++;
		return i;
	}

	/** Where the bracket opens that this is in, or -1. */
	int openAround(int at) {
		int depth = 0;
		for (int i = Math.min(at, code.length()) - 1; i >= 0; i--) {
			char c = code.charAt(i);
			if (isClosing(c)) depth++;
			else if (isOpening(c) && depth-- == 0) return i;
		}
		return -1;
	}

	/** Where a bracket is closed, or -1. */
	int closeOf(int open) {
		int depth = 0;
		for (int i = open; i < code.length(); i++) {
			char c = code.charAt(i);
			if (isOpening(c)) depth++;
			else if (isClosing(c) && --depth == 0) return i;
		}
		return -1;
	}

	/**
	 * What's in front of the code that this is in, like "PlayerJoinEvent.class, event ->" for the brackets of on.
	 *
	 * @param open where those brackets open
	 * @return null when this isn't in code there
	 */
	String lambdaStart(int open, int at) {
		int depth = 0;
		int arrow = -1;
		for (int i = open + 1; i < at; i++) {
			char c = code.charAt(i);
			if (isOpening(c)) depth++;
			else if (isClosing(c)) depth--;
			else if (depth == 0 && c == ',') arrow = -1;
			else if (depth == 0 && c == '>' && code.charAt(i - 1) == '-') arrow = i + 1;
		}
		return arrow < 0 ? null : code.substring(open + 1, arrow);
	}

	/** Whether this is in code that something else runs, and not just in a method. */
	boolean isInLambda(int at) {
		for (int open = openAround(at); open >= 0; open = openAround(open)) {
			if (code.charAt(open) == '(' && lambdaStart(open, at) != null) return true;
			if (code.charAt(open) == '{' && code.substring(0, before(open) + 1).endsWith("->")) return true;
		}
		return false;
	}

	/** What's in front of a dot, like "event.getEntity()". */
	String expressionBefore(int dot) {
		int start = dot;
		while (start > 0) {
			int last = before(start);
			if (charAt(last) == ')' || charAt(last) == ']') {
				start = openAround(last);
				if (start < 0) return "...";
				// With several brackets, the name is in front of the first ones.
				if (charAt(before(start)) == ')' || charAt(before(start)) == ']') continue;
				last = before(start);
			}
			String name = nameBefore(last + 1);
			if (!name.isEmpty()) start = last + 1 - name.length();
			if (charAt(before(start)) != '.') break;
			start = before(start);
		}
		String expression = text.substring(start, dot).strip();
		return expression.isEmpty() || expression.length() > LONGEST_EXPRESSION || expression.contains("\n") ? "..." : expression;
	}

	/** The value that an error is about: the compiler gives the place of its last brackets, or where its name starts. */
	String expressionAt(int at) {
		if (charAt(at) == '(') {
			int close = closeOf(at);
			return close < 0 ? "..." : expressionBefore(close + 1);
		}
		int end = charAt(at) == '.' ? from(at + 1) : at;
		while (Character.isJavaIdentifierPart(charAt(end)) && charAt(end) != 0) end++;
		return expressionBefore(end);
	}

	/** The name in front of a bracket, like "on" in on(...). Empty when there's none. */
	String nameBefore(int bracket) {
		int end = before(bracket) + 1;
		int start = end;
		while (start > 0 && Character.isJavaIdentifierPart(code.charAt(start - 1))) start--;
		return code.substring(start, end);
	}

	/** Whether the name in front of a bracket belongs to something else, like in menu.button(...). */
	boolean isAfterDot(int bracket) {
		return charAt(before(before(bracket) + 1 - nameBefore(bracket).length())) == '.';
	}

	/** What's between two brackets, split at the commas. It has the texts in it. */
	List<String> arguments(int open, int close) {
		List<String> arguments = new ArrayList<>();
		int depth = 0;
		int start = open + 1;
		for (int i = start; i <= close; i++) {
			char c = code.charAt(i);
			if (i == close || c == ',' && depth == 0) {
				String argument = text.substring(start, i).strip();
				if (!argument.isEmpty()) arguments.add(argument);
				start = i + 1;
			} else if (isOpening(c)) {
				depth++;
			} else if (isClosing(c)) {
				depth--;
			}
		}
		return arguments;
	}

	private static boolean isOpening(char c) {
		return c == '(' || c == '{' || c == '[';
	}

	private static boolean isClosing(char c) {
		return c == ')' || c == '}' || c == ']';
	}

	/** Counted from 1. */
	int lineOf(int at) {
		return (int) code.substring(0, at).replace("\r\n", "\n").chars().filter(c -> c == '\n' || c == '\r').count() + 1;
	}

	/** How far the line of this place is moved to the right. */
	private int indentation(int at) {
		int width = 0;
		for (int i = startOfLine(at); i < code.length(); i++) {
			char c = code.charAt(i);
			if (c == '\t') width += TAB_SIZE;
			else if (c == ' ') width++;
			else break;
		}
		return width;
	}

	private int startOfLine(int at) {
		return Math.max(code.lastIndexOf('\n', at - 1), code.lastIndexOf('\r', at - 1)) + 1;
	}

	/**
	 * Looks for a { that's never closed, or a } too many. Counting says that there is one, and the spaces in front of the lines
	 * say which.
	 *
	 * @return what's wrong, or null when there are as many of both
	 */
	String wrongBrace() {
		long opening = code.chars().filter(c -> c == '{').count();
		long closing = code.chars().filter(c -> c == '}').count();
		if (opening == closing) return null;
		boolean missing = opening > closing;
		List<Integer> open = new ArrayList<>();
		for (int i = 0; i < code.length(); i++) {
			if (code.charAt(i) == '{') open.add(i);
			if (code.charAt(i) != '}') continue;
			if (open.isEmpty()) return missing ? null : tooMany(i);
			int start = open.removeLast();
			boolean isFirst = before(i) < startOfLine(i);
			if (!isFirst) continue;
			int width = indentation(i);
			if (missing && width < indentation(start) && !open.isEmpty() && width == indentation(open.getLast())) return neverClosed(start);
			if (!missing && width > indentation(start)) return tooMany(i);
		}
		// What's left is only the right one when the spaces say so too.
		boolean isClear = missing && !open.isEmpty() && indentation(open.getLast()) == 0 && open.size() == 1
				&& !code.lines().skip(lineOf(open.getLast())).anyMatch(line -> line.startsWith("}"));
		return isClear ? neverClosed(open.getLast()) : missing ? "A } is missing somewhere." : "There's one } too many.";
	}

	private String neverClosed(int brace) {
		return "The { in line " + lineOf(brace) + " is never closed.";
	}

	private String tooMany(int brace) {
		return "The } in line " + lineOf(brace) + " is one too many.";
	}
}
