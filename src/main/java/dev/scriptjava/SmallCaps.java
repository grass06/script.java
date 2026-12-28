package dev.scriptjava;

/** Letters that are capital and small at once. */
final class SmallCaps {
	/** From a to z. The game has no small one for x. */
	private static final String LETTERS = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";

	private SmallCaps() {}

	static String of(String text) {
		return Placeholders.changeWords(text, words -> {
			StringBuilder small = new StringBuilder();
			for (char letter : words.toCharArray()) {
				// The small letters of other languages fit best next to these.
				char lower = Character.toLowerCase(letter);
				small.append(lower >= 'a' && lower <= 'z' ? LETTERS.charAt(lower - 'a') : lower);
			}
			return small.toString();
		});
	}
}
