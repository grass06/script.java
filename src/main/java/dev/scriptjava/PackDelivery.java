package dev.scriptjava;

import dev.scriptjava.PackFolder.Pack;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Tells the games of players where the resource pack is: before they join, and when there's a new one. */
final class PackDelivery implements Listener {
	/** Always the same, so that a new one takes the place of the old one. */
	private static final UUID ID = UUID.nameUUIDFromBytes(Marks.NAMESPACE.getBytes(StandardCharsets.UTF_8));
	/** When it takes longer, they can play already while their game is still downloading. */
	private static final Duration LONGEST_WAIT = Duration.ofMinutes(3);

	private final PackFolder folder;
	private final WebPages pages;
	private final Settings settings;
	private final Consumer<String> log;
	/** Where the last one was that someone's game knows about, by the ids of players. */
	private final Map<UUID, String> told = new ConcurrentHashMap<>();
	/** What their games said about that one. */
	private final Map<UUID, ResourcePackStatus> answers = new ConcurrentHashMap<>();
	/** What the console knows about already. */
	private final Set<String> explained = ConcurrentHashMap.newKeySet();

	PackDelivery(PackFolder folder, WebPages pages, Settings settings, Consumer<String> log) {
		this.folder = folder;
		this.pages = pages;
		this.settings = settings;
		this.log = log;
	}

	/** While they still look at the screen for joining. Every player has a thread of their own here, so it can wait. */
	@EventHandler
	public void onConfigure(AsyncPlayerConnectionConfigureEvent event) {
		Pack pack = folder.pack();
		if (pack == null) return;
		PlayerConfigurationConnection connection = event.getConnection();
		String address = address(pack, connection.getVirtualHost(), connection.getProfile().getName());
		if (address == null) return;
		CountDownLatch done = new CountDownLatch(1);
		send(connection.getAudience(), connection.getProfile().getId(), connection.getProfile().getName(), pack, address, done::countDown);
		long start = System.nanoTime();
		try {
			while (connection.isConnected() && System.nanoTime() - start < LONGEST_WAIT.toNanos()) {
				if (done.await(1, TimeUnit.SECONDS)) return;
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	/** There can be another one since then. */
	@EventHandler(priority = EventPriority.LOWEST)
	public void onJoin(PlayerJoinEvent event) {
		Player player = event.getPlayer();
		tell(player);
		help(player);
	}

	@EventHandler
	public void onQuit(PlayerQuitEvent event) {
		told.remove(event.getPlayer().getUniqueId());
		answers.remove(event.getPlayer().getUniqueId());
	}

	/** After something changed. */
	void tellAll(Collection<? extends Player> players) {
		players.forEach(this::tell);
	}

	/** SUCCESSFULLY_LOADED, DECLINED, FAILED_DOWNLOAD or FAILED_RELOAD, and ACCEPTED when a game didn't say anything yet. */
	ResourcePackStatus answer(Player player) {
		return switch (answers.get(player.getUniqueId())) {
			case SUCCESSFULLY_LOADED -> ResourcePackStatus.SUCCESSFULLY_LOADED;
			case DECLINED, DISCARDED -> ResourcePackStatus.DECLINED;
			case FAILED_DOWNLOAD, INVALID_URL -> ResourcePackStatus.FAILED_DOWNLOAD;
			case FAILED_RELOAD -> ResourcePackStatus.FAILED_RELOAD;
			case null, default -> ResourcePackStatus.ACCEPTED;
		};
	}

	/** Where the game of one of them gets it, or null. */
	String anyAddress(Collection<? extends Player> players) {
		return players.stream().map(player -> told.get(player.getUniqueId())).filter(Objects::nonNull).findFirst().orElse(null);
	}

	/** Who can do something about it doesn't always look at the console. */
	private void help(Player player) {
		if (answer(player) != ResourcePackStatus.FAILED_DOWNLOAD || !player.hasPermission("script.admin")) return;
		player.sendMessage(AdminCommand.clickable("Your game can't download the resource pack of this server. Click here to see what to do about it.",
				ClickEvent.runCommand("/script pack"), "/script pack").color(NamedTextColor.YELLOW));
	}

	private void tell(Player player) {
		Pack pack = folder.pack();
		if (pack == null) {
			answers.remove(player.getUniqueId());
			if (told.remove(player.getUniqueId()) != null) player.removeResourcePacks(ID);
			return;
		}
		String address = address(pack, player.getVirtualHost(), player.getName());
		if (address == null || address.equals(told.get(player.getUniqueId()))) return;
		send(player, player.getUniqueId(), player.getName(), pack, address, () -> {});
	}

	private String address(Pack pack, InetSocketAddress joined, String player) {
		String address = pages.address(joined, pack);
		if (address == null) explain("address", "Nobody knows with which address " + player + " joined, so there's no resource pack for them. Set web-address in config.yml.");
		return address;
	}

	private void send(Audience game, UUID id, String player, Pack pack, String address, Runnable done) {
		told.put(id, address);
		answers.remove(id);
		game.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
				.packs(ResourcePackInfo.resourcePackInfo(ID, URI.create(address), pack.hash()))
				.prompt(Texts.QUESTION.with())
				.required(settings.packRequired())
				.callback((_, status, _) -> {
					if (status.intermediate()) return;
					// Meanwhile there can be another one, and this one is gone.
					if (pack == folder.pack()) {
						answers.put(id, status);
						answered(player, pack, address, status);
						if (game instanceof Player online) help(online);
					}
					done.run();
				}).build());
	}

	private void answered(String player, Pack pack, String address, ResourcePackStatus status) {
		switch (status) {
			case FAILED_DOWNLOAD, INVALID_URL -> explain(address, "The game of " + player + " can't download the resource pack from " + address
					+ ". Use /script pack to see what to do about it.");
			case FAILED_RELOAD -> explain(pack.hash(), "The game of " + player + " can't use the resource pack. The log of the game says why.");
			default -> {}
		}
	}

	private void explain(String about, String message) {
		if (explained.add(about)) log.accept(message);
	}
}
