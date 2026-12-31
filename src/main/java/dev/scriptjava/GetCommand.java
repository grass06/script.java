package dev.scriptjava;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** What /script get does: it saves a script, a picture or a sound from a website. No script runs until someone turns it on. */
final class GetCommand {
	/** Sites that show code on a page with more around it, and where the code alone is. */
	private static final Map<Pattern, String> PAGES = new LinkedHashMap<>();

	static {
		PAGES.put(Pattern.compile("https://github\\.com/([^/]+/[^/]+)/blob/([^?#]+).*"), "https://raw.githubusercontent.com/$1/$2");
		PAGES.put(Pattern.compile("https://gist\\.github\\.com/([^/]+/\\w+)/?(?:[?#].*)?"), "https://gist.github.com/$1/raw");
		PAGES.put(Pattern.compile("https://gitlab\\.com/(.+)/-/blob/([^?#]+).*"), "https://gitlab.com/$1/-/raw/$2");
		PAGES.put(Pattern.compile("https://(?:www\\.)?pastebin\\.com/(\\w+)/?"), "https://pastebin.com/raw/$1");
		PAGES.put(Pattern.compile("https://pastes\\.dev/(\\w+)/?"), "https://api.pastes.dev/$1");
	}

	private static final Pattern COMMENT = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);
	private static final Pattern SCRIPT = Pattern.compile("\\bclass\\s+([A-Za-z_]\\w*)\\s+extends\\s+(?:dev\\.scriptjava\\.)?Script\\b");
	private static final String START = "https://";
	/** For items, texts and sounds, and the one for maps. */
	private static final String PACK = "pack";
	private static final String PICTURES = "pictures";
	private static final Set<String> PICTURE_ENDINGS = Set.of("png", "jpg", "jpeg", "gif", "bmp");
	/** What Windows doesn't allow in the name of a file. */
	private static final String WRONG = "\\\\:*?\"<>|\\p{Cntrl}";
	/** A file or a folder. When it starts with a dot, it's hidden or it's the folder above. */
	private static final String PART = "(?![. ])[^/" + WRONG + "]+(?<![. ])";
	private static final Pattern NAME = Pattern.compile(PART + "(/" + PART + ")*");

	private final ScriptManager scripts;
	private final Platform platform;
	private final Path folder;

	/** @param folder the one of script.java itself */
	GetCommand(ScriptManager scripts, Platform platform, Path folder) {
		this.scripts = scripts;
		this.platform = platform;
		this.folder = folder;
	}

	/** @param text the link, and maybe a name for the file */
	void run(String text, CommandSender who) {
		String link = text.split(" ", 2)[0];
		String name = text.substring(link.length()).strip();
		if (link.isEmpty()) {
			send(who, NamedTextColor.RED, "From where? Use /script get <link>. The link has to start with " + START + ".");
			return;
		}
		URI address = address(link);
		if (address == null) {
			send(who, NamedTextColor.RED, "'" + link + "' isn't a link. It has to start with " + START + ".");
			return;
		}
		if (!address.getScheme().equalsIgnoreCase("https") && !isThisComputer(address.getHost())) {
			send(who, NamedTextColor.RED, "Links have to start with " + START + ". With http://, others can change the file on its way to you.");
			return;
		}
		send(who, NamedTextColor.GRAY, "Asking " + address.getHost() + "...");
		platform.runAsync(() -> {
			byte[] content;
			try {
				content = Web.bytes(Web.to(address).build());
			} catch (WebException e) {
				platform.runSync(() -> send(who, NamedTextColor.RED, e.getMessage()));
				return;
			} catch (InterruptedException e) {
				// The server stops.
				Thread.currentThread().interrupt();
				return;
			}
			platform.runSync(() -> save(content, address.getPath(), name, who));
		});
	}

	/** Null when it isn't one. */
	private static URI address(String link) {
		try {
			URI address = new URI(codeAt(link));
			return address.getHost() != null && address.getScheme().matches("(?i)https?") ? address : null;
		} catch (URISyntaxException e) {
			return null;
		}
	}

	/** Nobody is in between then. */
	private static boolean isThisComputer(String host) {
		return host.equals("127.0.0.1") || host.equalsIgnoreCase("localhost");
	}

	/** People copy the link of the page that they see. This gives the one of the code on it. */
	static String codeAt(String link) {
		for (Map.Entry<Pattern, String> page : PAGES.entrySet()) {
			Matcher matcher = page.getKey().matcher(link);
			if (matcher.matches()) return matcher.replaceFirst(page.getValue());
		}
		return link;
	}

	private void save(byte[] content, String path, String name, CommandSender who) {
		String file = path.substring(path.lastIndexOf('/') + 1);
		String ending = PackFile.ending(content);
		if (ending == null) {
			String text = new String(content, StandardCharsets.UTF_8);
			if (text.stripLeading().matches("(?is)<(!doctype|html)\\b.*")) {
				send(who, NamedTextColor.RED, "That's a web page, and not the file itself. For a script, look for a button like \"Raw\" there. For a picture,"
						+ " right click on it and copy its own link.");
				return;
			}
			String script = className(text);
			if (script != null) {
				saveScript(script, text, who);
				return;
			}
			ending = PackFolder.ending(file);
			if (!PackFolder.USED.contains(ending)) {
				send(who, NamedTextColor.RED, "There's no script, picture or sound behind this link. A script has a class that extends Script.");
				return;
			}
		}
		if (name.isEmpty()) name = nameFromLink(file, ending);
		if (name.isEmpty()) send(who, NamedTextColor.RED, "How should it be called? Use /script get <link> <name>.");
		else saveFile(name, ending, content, who);
	}

	private static String nameFromLink(String file, String ending) {
		String name = file.replaceAll("[" + WRONG + "]", "_").replaceAll("^[. ]+|[. ]+$", "");
		// Some have the ending of what made the picture, like image.php.
		return fits(name, ending) ? name : name.replaceFirst("(?<=.)\\.[^.]*$", "");
	}

	/** Whether a name has the right ending. Pictures can have the one of another kind. */
	private static boolean fits(String name, String ending) {
		String has = PackFolder.ending(name);
		return has.equals(ending) || PICTURE_ENDINGS.contains(has) && PICTURE_ENDINGS.contains(ending);
	}

	private void saveFile(String typed, String ending, byte[] content, CommandSender who) {
		String place = typed.startsWith(PICTURES + "/") ? PICTURES : PACK;
		String name = typed.startsWith(place + "/") ? typed.substring(place.length() + 1) : typed;
		if (!NAME.matcher(name).matches()) {
			send(who, NamedTextColor.RED, "'" + typed + "' can't be the name of a file. It looks like bell, or like games/bell.");
			return;
		}
		if (!fits(name, ending)) name += "." + ending;
		PackFile.Kind kind;
		try {
			kind = PackFile.of(name, content).kind();
		} catch (IllegalArgumentException e) {
			send(who, NamedTextColor.RED, e.getMessage());
			return;
		}
		if (place.equals(PICTURES) && kind != PackFile.Kind.PICTURE) {
			send(who, NamedTextColor.RED, "Only pictures can be in the folder " + PICTURES + ".");
			return;
		}
		Path path = folder.resolve(place).resolve(name);
		try {
			Files.createDirectories(path.getParent());
			Files.write(path, content, StandardOpenOption.CREATE_NEW);
		} catch (FileAlreadyExistsException e) {
			send(who, NamedTextColor.RED, "There's a file called " + name + " in the folder " + place + " already. Use another name: /script get <link> <name>");
			return;
		} catch (IOException e) {
			send(who, NamedTextColor.RED, "Can't write " + name + ": " + e);
			return;
		}
		send(who, NamedTextColor.GREEN, name + " is in the folder " + place + " now.");
		String code = place.equals(PICTURES) ? "picture(\"" + name + "\", 3)"
				: kind == PackFile.Kind.SOUND ? "sound(player, \"" + name + "\")"
				: kind == PackFile.Kind.PROJECT ? "model(player.getLocation(), \"" + name + "\")"
				: "texture(item(Material.PAPER, \"" + name.substring(name.lastIndexOf('/') + 1, name.lastIndexOf('.')) + "\"), \"" + name + "\")";
		who.sendMessage(AdminCommand.clickable("In a script: " + code, ClickEvent.copyToClipboard(code), "Click to copy it").color(NamedTextColor.YELLOW));
	}

	private void saveScript(String name, String code, CommandSender who) {
		if (!scripts.addDisabled(name, code, who)) return;
		send(who, NamedTextColor.GREEN, name + " is in scripts/-" + name + ScriptFile.EXTENSION + " now. It's disabled, so it doesn't run yet.");
		String warning = "A script can do anything on the server's computer, so read it before you turn it on";
		String enable = "/script enable " + name;
		if (!(who instanceof Player)) {
			send(who, NamedTextColor.YELLOW, warning + " with " + enable + ".");
			return;
		}
		send(who, NamedTextColor.YELLOW, warning + ".");
		who.sendMessage(AdminCommand.clickable("Click here to read it.", ClickEvent.runCommand("/script edit " + name), "It opens in the game")
				.color(NamedTextColor.YELLOW));
		who.sendMessage(AdminCommand.clickable("Click here to turn it on.", ClickEvent.suggestCommand(enable), "Then press Enter")
				.color(NamedTextColor.YELLOW));
	}

	/** What the script in this file is called, or null when there's none. */
	static String className(String code) {
		Matcher script = SCRIPT.matcher(COMMENT.matcher(code).replaceAll(" "));
		return script.find() ? script.group(1) : null;
	}

	private static void send(CommandSender who, TextColor color, String text) {
		who.sendMessage(Component.text(text, color));
	}
}
