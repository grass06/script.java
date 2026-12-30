package dev.scriptjava;

import dev.scriptjava.PackFolder.Pack;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** What /script pack does: it says what's in the resource pack, where players get it, and what to do when that doesn't work. */
final class PackCommand {
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(8);
	/** So many names are in one line. */
	private static final int MOST_NAMES = 20;
	/** What the games of players say about it, and what that means. */
	private static final Map<ResourcePackStatus, String> ANSWERS = new LinkedHashMap<>();

	static {
		ANSWERS.put(ResourcePackStatus.SUCCESSFULLY_LOADED, "These players have it: ");
		ANSWERS.put(ResourcePackStatus.ACCEPTED, "Their games didn't answer yet: ");
		ANSWERS.put(ResourcePackStatus.DECLINED, "They don't want it: ");
		ANSWERS.put(ResourcePackStatus.FAILED_DOWNLOAD, "Their games can't download it: ");
		ANSWERS.put(ResourcePackStatus.FAILED_RELOAD, "Their games can't use it: ");
	}

	private final Platform platform;
	private final Settings settings;
	private final PackFolder folder;
	private final WebPages pages;
	private final PackDelivery delivery;

	PackCommand(Platform platform, Settings settings, PackFolder folder, WebPages pages, PackDelivery delivery) {
		this.platform = platform;
		this.settings = settings;
		this.folder = folder;
		this.pages = pages;
		this.delivery = delivery;
	}

	void run(CommandSender who) {
		folder.problems().forEach(problem -> send(who, NamedTextColor.RED, problem));
		Pack pack = folder.pack();
		if (pack == null) {
			send(who, NamedTextColor.YELLOW, "There's no resource pack. Put pictures, sounds or 3D models in the folder plugins/script.java/pack, and players get one with them.");
			return;
		}
		send(who, NamedTextColor.GOLD, "The resource pack for players has " + pack.content() + ".");
		sayWhoHasIt(who);
		if (pages.problem() != null) {
			send(who, NamedTextColor.RED, pages.problem());
			return;
		}
		String address = who instanceof Player player ? pages.address(player.getVirtualHost(), pack) : pages.address(null, pack);
		if (address == null) address = delivery.anyAddress(platform.players());
		if (address == null) {
			send(who, NamedTextColor.GRAY, "They download it from the address that they join with, on port " + pages.usedPort() + ". Use this command while someone is online, and it tries that.");
			return;
		}
		who.sendMessage(AdminCommand.clickable("They download it from " + address, ClickEvent.openUrl(address), "Click to try it in your browser")
				.color(NamedTextColor.YELLOW));
		tryIt(who, pack, address);
	}

	private void sayWhoHasIt(CommandSender who) {
		Map<ResourcePackStatus, List<String>> names = new EnumMap<>(ResourcePackStatus.class);
		for (Player player : platform.players()) names.computeIfAbsent(delivery.answer(player), _ -> new ArrayList<>()).add(player.getName());
		ANSWERS.forEach((answer, text) -> {
			List<String> all = names.get(answer);
			if (all == null) return;
			String some = String.join(", ", all.subList(0, Math.min(all.size(), MOST_NAMES))) + (all.size() > MOST_NAMES ? " and " + (all.size() - MOST_NAMES) + " more" : "") + ".";
			send(who, answer == ResourcePackStatus.SUCCESSFULLY_LOADED ? NamedTextColor.GREEN : NamedTextColor.YELLOW, text + some + switch (answer) {
				case DECLINED -> " In their list of servers, they can click on Edit and turn on the resource packs.";
				case FAILED_RELOAD -> " The logs of their games say why.";
				default -> "";
			});
		});
	}

	private void tryIt(CommandSender who, Pack pack, String address) {
		platform.runAsync(() -> {
			String problem;
			try {
				problem = problem(address, pack);
			} catch (InterruptedException e) {
				// The server stops.
				Thread.currentThread().interrupt();
				return;
			}
			platform.runSync(() -> {
				if (problem == null) send(who, NamedTextColor.GREEN, "The server tried that itself, and it works.");
				else help(who, problem, address);
			});
		});
	}

	/** Null when it's there. */
	private static String problem(String address, Pack pack) throws InterruptedException {
		try {
			HttpResponse<String> answer = Web.send(Web.to(URI.create(address)).method("HEAD", HttpRequest.BodyPublishers.noBody()).timeout(LONGEST_WAIT).build());
			if (answer.statusCode() == 200 && answer.headers().firstValueAsLong("content-length").orElse(-1) == pack.zip().length) return null;
			return "Something else answers there" + (answer.statusCode() == 200 ? "." : ", with error " + answer.statusCode() + ".");
		} catch (WebException e) {
			return e.getMessage();
		}
	}

	private void help(CommandSender who, String problem, String address) {
		send(who, NamedTextColor.RED, "The server tried that itself, and it doesn't work. " + problem);
		send(who, NamedTextColor.GRAY, "Some servers can't reach themselves, so try it in your browser too. When that can't download it either:");
		int port = settings.webPort();
		if (port == 0) {
			step(who, "Many hosts only let the game through on its port. Add a second port on the website of your host, and write its number in web-port in config.yml.");
		} else {
			step(who, "Port " + port + " has to be open. Many hosts have a page on their website where you can add it.");
			String host = URI.create(address).getHost();
			step(who, "When your host shows another number for that port, write that one in web-address in config.yml, like \"" + (host == null ? "play.example.com" : host) + ":25570\".");
		}
		if (!settings.webAddress().isEmpty()) step(who, "Is web-address in config.yml right? It's \"" + settings.webAddress() + "\" now.");
		step(who, "Use /script reload all after you change something there.");
	}

	private static void step(CommandSender who, String text) {
		send(who, NamedTextColor.YELLOW, "- " + text);
	}

	private static void send(CommandSender who, TextColor color, String text) {
		who.sendMessage(Component.text(text, color));
	}
}
