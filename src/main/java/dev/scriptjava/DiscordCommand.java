package dev.scriptjava;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.scriptjava.ArgumentType.Choice;
import dev.scriptjava.ArgumentType.Numeric;
import dev.scriptjava.ArgumentType.OneWord;
import dev.scriptjava.ArgumentType.Value;
import dev.scriptjava.CommandPattern.Part;
import dev.scriptjava.DiscordData.Option;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** A command of a {@link DiscordBot}. Chain its options: {@code bot.command("stop", ...).onlyFor("Staff")}. */
public final class DiscordCommand {
	/** What Discord takes as a name. */
	private static final Pattern NAME = Pattern.compile("[-_\\p{L}\\p{N}]{1,32}");
	private static final int MOST_LETTERS_ABOUT = 100;
	private static final int MOST_CHOICES = 25;
	/** Only on Discord servers where the bot is, and not in private messages. */
	private static final List<Integer> ON_SERVERS = List.of(0);

	private static final int TEXT = 3;
	private static final int WHOLE_NUMBER = 4;
	private static final int NUMBER = 10;

	final String name;
	private final CommandPattern pattern;
	private final String about;
	private final DiscordCommandCallback code;
	/** Empty for everyone. */
	private volatile List<String> roles = List.of();

	/** @throws IllegalArgumentException when Discord wouldn't take it */
	DiscordCommand(String name, String arguments, String about, DiscordCommandCallback code) {
		this.name = ScriptCommand.cleanName(name);
		this.about = about.strip();
		this.code = code;
		if (!NAME.matcher(this.name).matches()) {
			throw new IllegalArgumentException("'" + name + "' can't be a command on Discord. Use up to 32 letters, numbers, - and _.");
		}
		if (this.about.isEmpty() || this.about.length() > MOST_LETTERS_ABOUT) {
			throw new IllegalArgumentException("Say what /" + this.name + " does, in up to " + MOST_LETTERS_ABOUT
					+ " letters. Discord shows it next to the command.");
		}
		try {
			pattern = CommandPattern.parse(arguments, true);
			pattern.parts.forEach(DiscordCommand::check);
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException("Can't read \"" + arguments + "\": " + e.getMessage());
		}
	}

	private static void check(Part part) {
		if (part.isWord()) throw new IllegalArgumentException("On Discord, everything has to be in < > or [ ], like <" + part.name() + ">.");
		if (!(part.type() instanceof OneWord) && part.type() != ArgumentType.TEXT) {
			throw new IllegalArgumentException(part.shown() + " only works in the game. Use text or a number, or player for someone who's online.");
		}
	}

	/**
	 * Only lets people with one of these roles use it: {@code onlyFor("Staff")}. That's the name of a role on Discord, or its id. All
	 * others hear that they aren't allowed to.
	 */
	public DiscordCommand onlyFor(String... roles) {
		this.roles = List.of(roles);
		return this;
	}

	/** How Discord wants to know about it. */
	Map<String, Object> json() {
		return Map.of("name", name, "description", about, "options", pattern.parts.stream().map(DiscordCommand::option).toList(),
				"contexts", ON_SERVERS, "integration_types", ON_SERVERS);
	}

	private static Map<String, Object> option(Part part) {
		Map<String, Object> option = new LinkedHashMap<>();
		option.put("name", optionName(part));
		option.put("description", part.name());
		option.put("required", !part.optional());
		option.put("type", TEXT);
		if (part.type() instanceof Numeric number) {
			option.put("type", number.whole() ? WHOLE_NUMBER : NUMBER);
			option.put("min_value", number.min());
			option.put("max_value", number.max());
		} else if (part.type() instanceof Choice(List<String> choices) && choices.size() <= MOST_CHOICES) {
			option.put("choices", choices.stream().map(choice -> Map.of("name", choice, "value", choice)).toList());
		}
		return option;
	}

	private static String optionName(Part part) {
		return part.name().toLowerCase(Locale.ROOT).replaceAll("[^-_\\p{L}\\p{N}]", "_");
	}

	/** Runs on the main thread. */
	void run(DiscordUse use, List<Option> typed) {
		String shown = "/" + name;
		if (!roles.isEmpty() && roles.stream().noneMatch(use::hasRole)) {
			use.replyPrivately(Script.plain(Texts.NO_PERMISSION.with("command", shown)));
			return;
		}
		Args args;
		try {
			args = new Args(shown, pattern.parts, read(typed, use.script.platform()));
		} catch (CommandSyntaxException e) {
			use.replyPrivately(e.getRawMessage().getString());
			return;
		}
		if (!use.script.run("discord " + shown, () -> code.run(use, args))) {
			use.replyPrivately(Script.plain(Texts.WENT_WRONG.with("command", shown)));
		}
	}

	/** In the order of the pattern, with null for what was left out. */
	private List<Value> read(List<Option> typed, Platform platform) throws CommandSyntaxException {
		List<Value> values = new ArrayList<>();
		for (Part part : pattern.parts) {
			String text = typed.stream().filter(option -> option.name().equals(optionName(part))).findFirst()
					.map(option -> DiscordNames.clean(option.value().getAsString()).strip()).orElse(null);
			values.add(text == null ? null : read(part, text, platform));
		}
		return values;
	}

	private static Value read(Part part, String text, Platform platform) throws CommandSyntaxException {
		return part.type() instanceof OneWord type ? type.read(text, null, platform).find(null) : new Value(text, text);
	}
}
