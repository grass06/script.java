package dev.scriptjava.internal;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What to do about code that isn't Java. The compiler only says which character it wanted, and often in another place. */
final class SyntaxHints {
	/** What the compiler calls these errors. After the first one, the others are mostly wrong. */
	private static final Set<String> ERRORS = Set.of("expected", "expected2", "expected3", "expected4", "illegal.start.of.expr", "illegal.start.of.stmt",
			"illegal.start.of.type", "not.stmt", "premature.eof", "class.method.or.field.expected", "class.public.should.be.in.file", "else.without.if",
			"catch.without.try", "finally.without.try", "try.without.catch.finally.or.resource.decls", "orphaned", "illegal.char", "unclosed.char.lit",
			"unclosed.str.lit", "unclosed.text.block", "empty.char.lit", "variable.not.allowed", "invalid.meth.decl.ret.type.req",
			"statement.not.expected", "initializer.not.allowed");
	/** From programs for texts, or from Discord. */
	private static final String CURLY_QUOTES = "\u201c\u201d\u201e\u201f\u2018\u2019\u201a\u00ab\u00bb";
	private static final Pattern METHOD = Pattern.compile("(?:(?:public|private|protected|static|final)\\s+)*[\\w.]+(?:<[^(]*>)?(?:\\[])*\\s+\\w+\\s*\\([^()]*\\)\\s*(?:throws [\\w., ]+)?\\{");
	private static final Pattern WITHOUT_BRACKETS = Pattern.compile("(\\w+)[ \\t]+(\"[^\"\\n]*\")");
	private static final Pattern IN_SINGLE_QUOTES = Pattern.compile("'([^'\\n]*)'");
	private static final int LONGEST_TEXT = 40;

	private final String text;
	private final BareCode code;

	SyntaxHints(String text) {
		this.text = text;
		code = new BareCode(text);
	}

	static boolean isSyntaxError(String error) {
		return ERRORS.contains(error);
	}

	/**
	 * @param error what the compiler calls it, like "illegal.start.of.expr"
	 * @param message its text, like "';' expected"
	 * @param at the place in the file
	 * @return whole sentences, or "" when there's nothing to add
	 */
	String of(String error, String message, int at) {
		String hint = quotes(error, at);
		if (hint == null) hint = code(error, message, at);
		if (hint == null) hint = code.wrongBrace();
		if (hint == null) hint = openBracket(message, at);
		if (hint == null) hint = methodInMethod(error, message, at);
		return hint == null ? "" : hint;
	}

	private String quotes(String error, int at) {
		switch (error) {
			case "unclosed.str.lit" -> {
				return "The \" at the end of the text is missing.";
			}
			case "illegal.char" -> {
				return at < text.length() && CURLY_QUOTES.indexOf(text.charAt(at)) >= 0 ? "Quotes in code are straight: \"" : null;
			}
			case "unclosed.char.lit" -> {
				Matcher quoted = IN_SINGLE_QUOTES.matcher(text).region(at, text.length());
				boolean isShort = quoted.lookingAt() && quoted.group(1).length() <= LONGEST_TEXT;
				return "Text goes in double quotes" + (isShort ? ": \"" + quoted.group(1) + "\"" : ", like \"this\".");
			}
			default -> {
				return null;
			}
		}
	}

	/** About code that goes in the brackets of a method, like for an event. */
	private String code(String error, String message, int at) {
		char before = code.charAt(code.before(at));
		char next = code.charAt(code.from(at));
		// on(SomeEvent.class) { ... } and on(SomeEvent.class, event) -> { ... });
		if (message.equals("';' expected") && before == ')' && isCode(code.from(at))) {
			int close = code.before(at);
			String right = withCode(code.openAround(close), close);
			return right == null ? null : "The code goes inside of the brackets: " + right;
		}
		// playerCommand("home", (player, args)) { ... }
		int bracket = code.from(at);
		if (message.equals("-> expected") && next == ')' && isCode(code.from(bracket + 1))) {
			String right = withCode(code.openAround(bracket), bracket);
			if (right != null) return "The code goes inside of the brackets: " + right;
		}
		// on(SomeEvent.class, event { ... })
		if ((message.equals("')' or ',' expected") || message.equals("-> expected")) && next == '{' && (before == ')' || Character.isJavaIdentifierPart(before))) {
			int end = code.before(at);
			String names = before == ')' ? text.substring(code.openAround(end), end + 1) : code.nameBefore(at);
			return "There's an arrow missing: " + names + " -> {";
		}
		if (!error.equals("illegal.start.of.expr")) return withoutBrackets(error, at);
		if (code.charAt(at) == '>' && code.charAt(at - 1) == '=') return "The arrow is written -> in Java.";
		// later(5, { ... })
		if (code.charAt(at) == '{' && (before == ',' || before == '(')) {
			String right = withCode(code.openAround(at), at);
			return right == null ? null : "There's something missing before the {: " + right;
		}
		return null;
	}

	private boolean isCode(int at) {
		return code.charAt(at) == '{' || code.charAt(at) == '-' && code.charAt(at + 1) == '>';
	}

	/**
	 * How the method of these brackets is used, or null when it doesn't take code.
	 *
	 * @param end of what's already in there
	 */
	private String withCode(int open, int end) {
		return open < 0 ? null : ScriptMethods.withCode(code.nameBefore(open), code.isAfterDot(open), code.arguments(open, end));
	}

	/** send "Hello" */
	private String withoutBrackets(String error, int at) {
		if (!error.equals("not.stmt")) return null;
		Matcher statement = WITHOUT_BRACKETS.matcher(text).region(at, text.length());
		boolean isMethod = statement.lookingAt() && ScriptMethods.isOfScript(statement.group(1));
		return isMethod ? "Java needs brackets: " + statement.group(1) + "(" + statement.group(2) + ");" : null;
	}

	/** The end of on(SomeEvent.class, event -> { ... } or of command("hi", (sender, args) -> log("Hi"); */
	private String openBracket(String message, int at) {
		int open = code.openAround(at);
		if (!message.equals("')' or ',' expected") || code.charAt(open) != '(' || code.nameBefore(open).isEmpty()) return null;
		String line = code.lineOf(open) == code.lineOf(at) ? "" : " in line " + code.lineOf(open);
		String bracket = "The ( of " + code.nameBefore(open) + line + " is still open";
		if (code.charAt(code.before(at)) == '}') return bracket + ", so write }); here.";
		return code.charAt(code.from(at)) == ';' ? bracket + "." : null;
	}

	private String methodInMethod(String error, String message, int at) {
		if (!error.equals("illegal.start.of.expr") && !message.equals("';' expected")) return null;
		int start = at;
		// The compiler can also stop after the name.
		if (code.charAt(code.from(at)) == '(') {
			while (start > 0 && ";{}".indexOf(code.charAt(start - 1)) < 0) start--;
			start = code.from(start);
		}
		Matcher method = METHOD.matcher(code.code()).region(start, code.code().length());
		if (!method.lookingAt() || method.group().matches("(?s)(?:new|return|else|throw)\\s.*")) return null;
		return "A method can't be inside of another one. Put it below that one.";
	}
}
