package dev.scriptjava;

import java.lang.module.ModuleDescriptor.Version;
import java.net.URI;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/** Tells admins when there's a newer script.java. It never installs anything. */
final class NewVersion implements Listener {
	private static final URI NEWEST = URI.create("https://hangar.papermc.io/api/v1/projects/ScriptJava/latestrelease");
	private static final String PAGE = "https://hangar.papermc.io/grass06/ScriptJava";
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/** Where the newest number comes from. */
	@FunctionalInterface
	interface Source {
		String newest() throws Exception;
	}

	private final Platform platform;
	private final Settings settings;
	private final Source source;
	/** Null when this is the newest one, as far as anyone knows. */
	private volatile String newer;
	/** The admins who know about that one. */
	private final Set<UUID> told = ConcurrentHashMap.newKeySet();

	NewVersion(Platform platform, Settings settings, Source source) {
		this.platform = platform;
		this.settings = settings;
		this.source = source;
	}

	static String fromHangar() throws InterruptedException {
		return Web.text(Web.to(NEWEST).timeout(LONGEST_WAIT).build());
	}

	/** Waits for the website, so it can't be on the main thread. */
	void look() {
		if (!settings.looksForUpdates()) return;
		String newest;
		try {
			newest = source.newest().strip();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return;
		} catch (Exception e) {
			// The next time is soon enough, and nobody has to do anything about it.
			return;
		}
		if (!isNewer(newest) || newest.equals(newer)) return;
		newer = newest;
		told.clear();
		platform.log(Level.INFO, text() + "Get it at " + PAGE, null);
		platform.runSync(() -> platform.players().forEach(this::tell));
	}

	private boolean isNewer(String version) {
		return version.matches("\\d+(\\.\\d+)+") && Version.parse(version).compareTo(Version.parse(platform.ownVersion())) > 0;
	}

	private String text() {
		return "script.java " + newer + " is out, and this server has " + platform.ownVersion() + ". ";
	}

	@EventHandler(priority = EventPriority.MONITOR)
	public void onJoin(PlayerJoinEvent event) {
		tell(event.getPlayer());
	}

	private void tell(Player player) {
		if (newer == null || !settings.looksForUpdates() || !player.hasPermission("script.admin") || !told.add(player.getUniqueId())) return;
		player.sendMessage(Component.text(text() + "Click here to get it.", NamedTextColor.GREEN).clickEvent(ClickEvent.openUrl(PAGE)));
	}
}
