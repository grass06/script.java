package dev.scriptjava;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;

/** How the chat looks. When more than one script says that, the one that loaded last counts. */
public final class ChatFormat {
	/** Writes a tag at the end of each color too, so that the ones in a message don't go on behind it. */
	private static final MiniMessage CLOSED = MiniMessage.builder().strict(true).build();

	private final ScriptRuntime script;
	private final ChatCallback code;
	/** The permission for them. Null when nobody can use any. */
	private volatile String colors;

	ChatFormat(ScriptRuntime script, ChatCallback code) {
		this.script = script;
		this.code = code;
	}

	/** Who has this permission can write in color, with {@code <red>} or {@code &c}. For the others those show as typed. */
	public ChatFormat colors(String permission) {
		colors = permission;
		return this;
	}

	/** The message can still change until all events are done, so the look comes after them. */
	void listen() {
		script.listen(AsyncChatEvent.class, EventPriority.HIGH, event -> event.renderer(new Look(event.renderer())));
	}

	/** What someone wrote, as text that can go in the middle of other text. */
	private String words(Player player, Component message) {
		String words = CLOSED.serialize(message);
		String permission = colors;
		if (permission != null && player.hasPermission(permission)) {
			words = CLOSED.serialize(MiniMessage.miniMessage().deserialize(Placeholders.typedColors(words)));
		}
		return Placeholders.stop(words);
	}

	/** Of one message. It's the same for everyone who sees it. */
	private final class Look implements ChatRenderer {
		private final ChatRenderer usual;
		private boolean isMade;
		/** Null when the message stays as it is. */
		private Component line;

		private Look(ChatRenderer usual) {
			this.usual = usual;
		}

		@Override
		public Component render(Player player, Component name, Component message, Audience viewer) {
			if (!isMade) {
				isMade = true;
				script.run("chatFormat", () -> {
					String look = code.look(player, words(player, message));
					if (look != null) line = Script.textFor(player, look);
				});
			}
			return line == null ? usual.render(player, name, message, viewer) : line;
		}
	}
}
