package dev.scriptjava;

import io.papermc.paper.dialog.DialogResponseView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.entity.Player;

/**
 * A window where a player can fill something in, made by Minecraft itself. Chain what's in it: {@code form("Report")
 * .text("who", "Who?").button("Send", (player, answers) -> ... answers.text("who") ...).open(player)}.
 */
public final class Form {
	/** Something to fill in. */
	sealed interface Field {
		String name();

		/** What it says next to it. */
		String label();

		/** Turns what a player's game sent into the answer. That can be anything, because players can change their game. */
		Object read(DialogResponseView sent);
	}

	/** @param most so many letters fit in it */
	record Text(String name, String label, String start, int most, boolean isLong) implements Field {
		static final int LINE = 256;
		static final int LONG = 4000;

		Text(String name, String label, String start, boolean isLong) {
			this(name, label, start, Math.max(start.length(), isLong ? LONG : LINE), isLong);
		}

		@Override
		public String read(DialogResponseView sent) {
			String text = sent.getText(name);
			if (text == null) return "";
			String clean = isLong ? text : text.replaceAll("\\R", " ");
			return clean.length() > most ? clean.substring(0, most) : clean;
		}
	}

	record Checkbox(String name, String label, boolean start) implements Field {
		@Override
		public Boolean read(DialogResponseView sent) {
			return Boolean.TRUE.equals(sent.getBoolean(name));
		}
	}

	/** @param start one of the answers */
	record Choice(String name, String label, List<String> options, String start) implements Field {
		/** What the code gets, without colours. */
		List<String> answers() {
			return options.stream().map(Choice::answer).toList();
		}

		private static String answer(String option) {
			return Script.plain(Script.text(option));
		}

		@Override
		public String read(DialogResponseView sent) {
			String chosen = sent.getText(name);
			return chosen != null && answers().contains(chosen) ? chosen : start;
		}
	}

	record Slider(String name, String label, int lowest, int highest, int start) implements Field {
		@Override
		public Integer read(DialogResponseView sent) {
			Float number = sent.getFloat(name);
			return number == null ? start : Math.clamp(Math.round(number), lowest, highest);
		}
	}

	record Button(String text, PlayerThingCallback<Answers> code) {}

	/** What shows a form, and runs the code of its buttons. */
	interface Owner {
		void showForm(Player player, Form form);

		void formDone(Player player, TaskCallback code);
	}

	private final Owner owner;
	final String title;
	final List<String> lines = new ArrayList<>();
	final List<Field> fields = new ArrayList<>();
	final List<Button> buttons = new ArrayList<>();
	/** Only for forms with two buttons. */
	boolean escapePressesLast;
	/** With more room for each field. */
	boolean isWide;

	Form(Owner owner, String title) {
		this.owner = owner;
		this.title = title;
	}

	/** Adds text to read, above what players fill in. */
	public Form line(String text) {
		lines.add(text);
		return this;
	}

	/** Adds a place to type something short: {@code text("who", "Who?")}. The answer is {@code answers.text("who")}. */
	public Form text(String name, String question) {
		return text(name, question, "");
	}

	/** @param start what's in there already */
	public Form text(String name, String question, String start) {
		return add(new Text(name, question, start, false));
	}

	/** Adds a bigger place to type, with more than one line. The answer is {@code answers.text(name)}. */
	public Form longText(String name, String question) {
		return longText(name, question, "");
	}

	/** @param start what's in there already */
	public Form longText(String name, String question, String start) {
		return add(new Text(name, question, start, true));
	}

	/** Adds something to turn on or off: {@code checkbox("pvp", "Allow PvP")}. The answer is {@code answers.checked("pvp")}. */
	public Form checkbox(String name, String text) {
		return checkbox(name, text, false);
	}

	/** @param start whether it's on already */
	public Form checkbox(String name, String text, boolean start) {
		return add(new Checkbox(name, text, start));
	}

	/** Adds a button that goes through these options: {@code choice("team", "Team", "Red", "Blue")}. The answer is {@code answers.text("team")}. */
	public Form choice(String name, String question, String... options) {
		return choice(name, question, List.of(options));
	}

	/** Like the other one, with the options in a list. */
	public Form choice(String name, String question, List<String> options) {
		if (options.isEmpty()) throw new IllegalArgumentException("\"" + name + "\" needs at least one option.");
		return choice(name, question, options, options.getFirst());
	}

	/** @param start the option that's chosen already */
	public Form choice(String name, String question, List<String> options, String start) {
		Choice choice = new Choice(name, question, List.copyOf(options), Choice.answer(start));
		List<String> answers = choice.answers();
		if (answers.stream().distinct().count() < options.size()) {
			throw new IllegalArgumentException("Two options of \"" + name + "\" are the same.");
		}
		if (!answers.contains(choice.start)) {
			throw new IllegalArgumentException("\"" + choice.start + "\" isn't an option of \"" + name + "\", only " + Plural.list(answers, "and") + ".");
		}
		return add(choice);
	}

	/** Adds a slider for a whole number: {@code slider("amount", "How many?", 1, 64)}. The answer is {@code answers.number("amount")}. */
	public Form slider(String name, String question, int lowest, int highest) {
		return slider(name, question, lowest, highest, lowest);
	}

	/** @param start where it is at first */
	public Form slider(String name, String question, int lowest, int highest, int start) {
		if (lowest >= highest) throw new IllegalArgumentException("The highest number of \"" + name + "\" has to be more than the lowest.");
		return add(new Slider(name, question, lowest, highest, Math.clamp(start, lowest, highest)));
	}

	Form add(Field field) {
		// It's what Minecraft allows.
		if (!field.name().matches("[A-Za-z0-9_]+")) {
			throw new IllegalArgumentException("'" + field.name() + "' can't be a name here. Use letters, numbers and _, like \"amount\".");
		}
		if (fields.stream().anyMatch(other -> other.name().equals(field.name()))) {
			throw new IllegalArgumentException("There are two called \"" + field.name() + "\" in this form.");
		}
		fields.add(field);
		return this;
	}

	/** Adds a button at the bottom. It closes the form and runs the code. Escape closes it too, and then nothing runs. */
	public Form button(String text, PlayerThingCallback<Answers> code) {
		buttons.add(new Button(text, code));
		return this;
	}

	/** Adds a button for code that doesn't need the answers, like "Cancel". */
	public Form button(String text, PlayerCallback code) {
		return button(text, (player, _) -> code.run(player));
	}

	/** Shows it to a player. */
	public void open(Player player) {
		if (buttons.isEmpty()) throw new IllegalStateException("This form has no button. Add one with .button(\"Send\", (player, answers) -> ...).");
		owner.showForm(player, this);
	}

	void clicked(Player player, Button button, DialogResponseView sent) {
		Map<String, Object> answers = new LinkedHashMap<>();
		for (Field field : fields) answers.put(field.name(), field.read(sent));
		owner.formDone(player, () -> button.code.run(player, new Answers(answers)));
	}
}
