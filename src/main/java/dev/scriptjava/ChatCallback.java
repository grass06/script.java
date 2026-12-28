package dev.scriptjava;

import org.bukkit.entity.Player;

/** Says how a message in the chat looks. */
@FunctionalInterface
public interface ChatCallback {
	/**
	 * @param message what the player wrote. Tags and placeholders in there show as typed
	 * @return the whole line, with MiniMessage colours. Null leaves it as it is
	 */
	String look(Player player, String message) throws Exception;
}
