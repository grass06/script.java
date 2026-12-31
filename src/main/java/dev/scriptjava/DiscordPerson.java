package dev.scriptjava;

import java.util.Locale;
import java.util.Set;

/**
 * Someone on Discord who wrote something or used a command.
 *
 * @param name what people see on that Discord server
 * @param roles the ids of their roles, and the names like {@link #named} writes them
 * @param whenNamesAreMissing runs when a role is asked for by its name, and there are only ids
 */
record DiscordPerson(String id, String name, Set<String> roles, Runnable whenNamesAreMissing) {
	/** So that nobody can call a role like the id of another one. */
	static String named(String role) {
		return "@" + role.toLowerCase(Locale.ROOT);
	}

	/** @param role its name or its id */
	boolean hasRole(String role) {
		String asked = role.strip();
		if (roles.contains(asked)) return true;
		if (asked.matches("\\d+")) return false;
		whenNamesAreMissing.run();
		return roles.contains(named(asked.replaceFirst("^@", "")));
	}
}
