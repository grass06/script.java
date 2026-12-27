package dev.scriptjava;

import dev.scriptjava.Form.Checkbox;
import dev.scriptjava.Form.Choice;
import dev.scriptjava.Form.Field;
import dev.scriptjava.Form.Slider;
import dev.scriptjava.Form.Text;
import dev.scriptjava.ScriptSettings.Asked;
import dev.scriptjava.internal.PlainData;
import dev.scriptjava.internal.SettingsText;
import dev.scriptjava.internal.TypedValue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;

/** What someone can fill in to change the settings of a script. The ones that don't fit in a form are only in the file. */
final class SettingsFields {
	/** An enum with more than these, like Material, is something to type. */
	private static final int MOST_OPTIONS = 20;
	/** Room for a number. */
	private static final int SHORT = 40;
	/** A text with more letters than this gets a bigger place. */
	private static final int ONE_LINE = 200;
	/** The least room in one of those. */
	private static final int LONG = 1000;
	/** What a game sends for each field besides what's in it, in letters. */
	private static final int EXTRA = 100;
	/** So much of a comment has room next to a field. */
	private static final int COMMENT = 55;

	/**
	 * @param shown what was in there when it opened
	 * @param isRight whether the script could use what's in the file
	 */
	private record Place(String setting, Asked asked, Field field, Object shown, boolean isRight) {}

	private final String fileName;
	private final List<Place> places = new ArrayList<>();
	private final List<String> onlyInFile = new ArrayList<>();
	/** A game can only send so many letters at once. */
	private int room = EditedFile.MOST;

	/** @param file what's in it now. It gets the settings that it doesn't have */
	SettingsFields(Map<String, Asked> asked, SettingsText file, String fileName) {
		this.fileName = fileName;
		asked.forEach((name, setting) -> {
			// Without a value it's the usual one, also when someone left out what's behind the name.
			if (file.get(name) == null) file.set(name, PlainData.of(setting.usual(), ""));
			Place place = place(name, setting, file.get(name));
			int needed = place == null ? 0 : EXTRA + (place.field instanceof Text text ? text.most() : 0);
			if (place == null || needed > room) {
				onlyInFile.add(name);
				return;
			}
			room -= needed;
			places.add(place);
		});
	}

	/** Null when it doesn't fit in a form. */
	private Place place(String name, Asked asked, Object inFile) {
		Object usual = asked.usual();
		boolean isList = isList(usual);
		List<?> lines = isList && inFile instanceof List<?> items ? items : Collections.singletonList(inFile);
		if (PlainData.of(usual, "") instanceof Map<?, ?>
				|| !lines.stream().allMatch(line -> line instanceof String text && !(isList && text.contains("\n")))) return null;
		Object value = usual;
		boolean isRight = true;
		try {
			value = TypedValue.ofSetting(name, fileName).toTypeOf(usual, inFile);
		} catch (IllegalStateException e) {
			isRight = false;
		}
		String id = "s" + places.size();
		String label = label(name, asked.comment());
		if (value instanceof Boolean flag) return new Place(name, asked, new Checkbox(id, label, flag), flag, isRight);
		if (value instanceof Enum<?> constant && constant.getDeclaringClass().getEnumConstants().length <= MOST_OPTIONS) {
			List<String> options = Arrays.stream(constant.getDeclaringClass().getEnumConstants()).map(Enum::name).toList();
			return new Place(name, asked, new Choice(id, label, options, constant.name()), constant.name(), isRight);
		}
		String text = String.join("\n", lines.stream().map(String.class::cast).toList());
		boolean isLong = isList || text.contains("\n") || text.length() > ONE_LINE;
		int most = isLong ? Math.clamp(text.length() * 2L, LONG, Text.LONG) : usual instanceof Number ? SHORT : Text.LINE;
		return text.length() > most ? null : new Place(name, asked, new Text(id, label, text, most, isLong), text, isRight);
	}

	private static boolean isList(Object usual) {
		return usual instanceof Collection<?> || usual.getClass().isArray();
	}

	private static String label(String name, List<String> comment) {
		String about = String.join(" ", comment).replaceAll("\\s+", " ").strip();
		if (about.length() > COMMENT) {
			int space = about.lastIndexOf(' ', COMMENT);
			about = about.substring(0, space > 0 ? space : COMMENT) + "…";
		}
		return Script.escape(name) + (about.isEmpty() ? "" : " <gray>- " + Script.escape(about));
	}

	/** @param typed what someone filled in before, or null for what's in the file */
	void addTo(Form form, Answers typed) {
		if (!onlyInFile.isEmpty()) form.line("<gray>Only the file has " + Script.escape(Plural.list(onlyInFile, "and")) + ".");
		for (Place place : places) form.add(typed == null ? place.field : with(place.field, typed));
	}

	private static Field with(Field field, Answers typed) {
		return switch (field) {
			case Text text -> new Text(text.name(), text.label(), typed.text(text.name()), text.most(), text.isLong());
			case Checkbox box -> new Checkbox(box.name(), box.label(), typed.checked(box.name()));
			case Choice choice -> new Choice(choice.name(), choice.label(), choice.options(), typed.text(choice.name()));
			case Slider slider -> slider;
		};
	}

	/**
	 * Puts what someone changed in the file.
	 *
	 * @return the first thing that's wrong with it, or null. The others are in the file then
	 */
	String change(SettingsText file, Answers typed) {
		String mistake = null;
		for (Place place : places) {
			Object now = place.shown instanceof Boolean ? (Object) typed.checked(place.field.name()) : typed.text(place.field.name());
			if (place.isRight && now.equals(place.shown)) continue;
			try {
				Object value = now instanceof String text ? toValue(place, text) : now;
				if (!file.set(place.setting, value, place.asked.comment().toArray(String[]::new))) {
					throw new IllegalStateException("'" + place.setting + "' can't be changed here, because of how it's written in " + fileName + ".");
				}
			} catch (IllegalStateException e) {
				if (mistake == null) mistake = e.getMessage();
			}
		}
		return mistake;
	}

	private Object toValue(Place place, String typed) {
		Object usual = place.asked.usual();
		if (!isList(usual)) return toOne(place, typed);
		List<Object> items = new ArrayList<>();
		for (String line : typed.split("\n", -1)) {
			// Between numbers it means nothing.
			if (!line.isBlank() || isText(usual)) items.add(toOne(place, line));
		}
		// Nobody sees that there's one more line at the end.
		boolean endsEmpty = place.shown instanceof String shown && shown.endsWith("\n");
		while (!items.isEmpty() && items.getLast() instanceof String last && last.isBlank() && (!endsEmpty || items.size() == 1)) items.removeLast();
		return items;
	}

	/** Numbers and true/false as they are, and everything else the way someone typed it. */
	private Object toOne(Place place, String typed) {
		Object usual = place.asked.usual();
		String text = isText(usual) ? typed : typed.strip();
		Object plain = PlainData.of(TypedValue.ofSetting(place.setting, fileName).toTypeOf(usual, text), "");
		if (plain instanceof List<?> items) plain = items.isEmpty() ? null : items.getFirst();
		return plain instanceof Number || plain instanceof Boolean ? plain : text;
	}

	/** Whether spaces in it are more than a mistake. */
	private static boolean isText(Object usual) {
		return switch (usual) {
			case String _, Character _, Component _ -> true;
			case Collection<?> items -> items.stream().allMatch(SettingsFields::isText);
			case Object[] items -> isText(Arrays.asList(items));
			default -> false;
		};
	}
}
