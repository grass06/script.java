package dev.scriptjava;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SmallCapsTest {
	@Test
	void lettersAreSmallAndCapital() {
		assertEquals("ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ", Script.smallCaps("abcdefghijklmnopqrstuvwxyz"));
		assertEquals("ʜᴇʟʟᴏ, ꜱᴛᴇᴠᴇ_1!", Script.smallCaps("Hello, STEVE_1!"));
		assertEquals("éᴛé привет ß", Script.smallCaps("Été ПРИВЕТ ß"));
		assertEquals("", Script.smallCaps(""));
	}

	@Test
	void tagsAndPlaceholdersStillWork() {
		assertEquals("<green>ʜɪ <bold>ʏᴏᴜ</bold>", Script.smallCaps("<green>Hi <bold>you</bold>"));
		assertEquals("<#4DCDA4>ᴀ<gradient:#4DCDA4:red>ʙ", Script.smallCaps("<#4DCDA4>a<gradient:#4DCDA4:red>b"));
		assertEquals("<hover:show_text:'<red>Don\\'t > click'>ᴀ</hover>", Script.smallCaps("<hover:show_text:'<red>Don\\'t > click'>a</hover>"));
		assertEquals("ᴘɪɴɢ: %player_ping%, 100% ᴏꜰ 5%", Script.smallCaps("Ping: %player_ping%, 100% of 5%"));
		assertEquals("1 < 2 ᴀɴᴅ 3 > 2", Script.smallCaps("1 < 2 and 3 > 2"));
		assertEquals("\u00a7aʜɪ", Script.smallCaps("\u00a7aHi"));
	}
}
