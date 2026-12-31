package dev.scriptjava;

/** Code that runs when someone uses a command on Discord, and gets the arguments by their names. */
@FunctionalInterface
public interface DiscordCommandCallback {
	/** @param args what was typed after the command, like {@code args.text("reason")} */
	void run(DiscordUse use, Args args) throws Exception;
}
