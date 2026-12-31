package dev.scriptjava;

import dev.scriptjava.internal.ClasspathFinder;
import dev.scriptjava.internal.ScriptCompiler;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Registry;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** The plugin: starts everything, and saves and stops it again. */
public final class ScriptJava extends JavaPlugin implements Listener {
	private static final long AUTOSAVE_TICKS = 5 * 60 * 20;
	private static final long LOOK_TICKS = 10;
	private static final long BOARD_TICKS = 10;
	/** After the start, until it asks whether there's a new version. */
	private static final long UPDATE_WAIT_TICKS = 10 * 20;
	private static final long DAY_TICKS = 24 * 60 * 60 * 20;
	/** How long the server waits for messages to Discord when it stops. */
	private static final Duration LAST_WORDS = Duration.ofSeconds(5);

	private final Settings settings = new Settings(this::readConfig);
	private TextsFile texts;
	private Path variablesFile;
	private Backups backups;
	private ScriptCompiler compiler;
	private ScriptManager scripts;
	private boolean scriptsLoaded;
	private PackFolder pack;
	private WebPages pages;
	private PackDelivery delivery;
	private VsCode vscode;
	private DiscordBots discordBots;

	@Override
	public void onEnable() {
		if (!ScriptCompiler.available()) {
			getLogger().severe("script.java needs a JDK to compile scripts, but this server runs on a Java without a compiler: "
					+ System.getProperty("java.home") + ". Start the server with a JDK, for example Eclipse Temurin.");
			getServer().getPluginManager().disablePlugin(this);
			return;
		}
		Path scriptsFolder = getDataPath().resolve("scripts");
		Path sharedFolder = getDataPath().resolve("shared");
		Path librariesFolder = getDataPath().resolve("libraries");
		variablesFile = getDataPath().resolve("variables.yml");
		backups = new Backups(getDataPath().resolve("backups"));
		try {
			if (Files.notExists(scriptsFolder)) writeExample(scriptsFolder);
			Files.createDirectories(sharedFolder);
			Files.createDirectories(librariesFolder);
			Files.createDirectories(getDataPath().resolve("pictures"));
			Files.createDirectories(getDataPath().resolve("pack"));
			Script.vars.load(variablesFile, getLogger()::warning);
		} catch (IOException e) {
			getLogger().log(Level.SEVERE, "script.java can't use its folder, so it turns itself off", e);
			getServer().getPluginManager().disablePlugin(this);
			return;
		}

		texts = new TextsFile(getDataPath().resolve("texts.yml"), getLogger()::info);
		settings.read();
		BukkitPlatform platform = new BukkitPlatform(this);
		// The last one to add commands, so that the ones of scripts go before the ones of plugins.
		getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS
				.newHandler(event -> platform.newDispatcher(event.registrar().getDispatcher())).priority(Integer.MAX_VALUE));
		compiler = new ScriptCompiler(findClasspath());
		scripts = new ScriptManager(scriptsFolder, sharedFolder, getDataPath().resolve("settings"), compiler, platform,
				new ErrorReporter(platform, () -> System.nanoTime() / 1_000_000, settings::givesTips), getClassLoader(),
				new Libraries(librariesFolder, settings::libraries, MavenCentral::get, platform));
		if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) PlaceholderApi.connect(getPluginMeta().getVersion());
		PlayerMoney.own = new OwnBank(settings::money);
		if (getServer().getPluginManager().isPluginEnabled("Vault")) VaultBank.connect();
		vscode = new VsCode(new VsCodeFolder(Path.of("").toAbsolutePath(), getDataPath().toAbsolutePath(), getFile().toPath().toAbsolutePath(), compiler::jars,
				getPluginMeta().getVersion(), System.getProperty("os.name"), System.getProperty("os.arch"), VsCodeFolder.DOWNLOADS),
				platform, settings, VsCode::freeMemory, ProcessBuilder::start, new ServerAddress(InetAddress::getAllByName, ServerAddress.WEBSITE));
		getServer().getPluginManager().registerEvents(this, this);
		getServer().getPluginManager().registerEvents(new BlockVariables(code -> getServer().getScheduler().runTask(this, code)), this);
		getServer().getPluginManager().registerEvents(new Worlds(), this);
		getServer().getPluginManager().registerEvents(new Fireworks(), this);
		getServer().getPluginManager().registerEvents(new PutAway.Returning(platform), this);
		OwnBlocks blocks = platform.blocks();
		blocks.read();
		OwnBlocks.current = blocks;
		pack = new PackFolder(getDataPath().resolve("pack"), getLogger()::info, blocks::known, name -> Registry.SOUND_EVENT.get(name) != null);
		PackFolder.current = pack;
		ScriptModels.watch(platform, this);
		Toasts.current = new Toasts(new BukkitAdvancements(), getLogger()::warning);
		Advancements.current = platform.advancements();
		pages = new WebPages(pack, platform.websites(), settings, getServer().getPort(), getLogger()::warning);
		WebPages.current = pages;
		discordBots = platform.discordBots();
		// A script that loads again takes its pages away and puts them back.
		platform.websites().whenChanged(() -> {
			if (isEnabled()) getServer().getScheduler().runTask(this, pages::update);
		});
		delivery = new PackDelivery(pack, pages, settings, getLogger()::warning);
		getServer().getPluginManager().registerEvents(delivery, this);
		getCommand("script").setExecutor(new AdminCommand(scripts, platform, settings, this::saveVariables, vscode::run,
				new PackCommand(platform, settings, pack, pages, delivery)::run, getDataPath()));
		readPack();
		settings.whenRead(this::readPack);
		// Not like above: nobody waits for it, and with many files it takes a while.
		blocks.whenNew(() -> getServer().getScheduler().runTaskAsynchronously(this, () -> {
			if (pack.read() && isEnabled()) getServer().getScheduler().runTask(this, this::showPack);
		}));
		NewVersion newVersion = new NewVersion(platform, settings, NewVersion::fromHangar);
		getServer().getPluginManager().registerEvents(newVersion, this);
		// For when the server is running already and that event is over.
		getServer().getScheduler().runTask(this, this::loadScripts);
		getServer().getScheduler().runTaskTimer(this, platform::updateBoards, BOARD_TICKS, BOARD_TICKS);
		getServer().getScheduler().runTaskTimerAsynchronously(this, this::autosave, AUTOSAVE_TICKS, AUTOSAVE_TICKS);
		getServer().getScheduler().runTaskTimerAsynchronously(this, newVersion::look, UPDATE_WAIT_TICKS, DAY_TICKS);
	}

	private FileConfiguration readConfig() {
		texts.read();
		saveDefaultConfig();
		reloadConfig();
		return getConfig();
	}

	private void writeExample(Path scriptsFolder) throws IOException {
		Files.createDirectories(scriptsFolder);
		try (InputStream example = getResource("example/Welcome.java")) {
			Files.copy(example, scriptsFolder.resolve("-Welcome.java"));
		}
	}

	private List<Path> findClasspath() {
		List<ClassLoader> plugins = Arrays.stream(getServer().getPluginManager().getPlugins())
				.map(plugin -> plugin.getClass().getClassLoader())
				.toList();
		return ClasspathFinder.find(getServer().getClass().getClassLoader(), plugins, Path.of(""));
	}

	/** By now every plugin and world is there, so scripts can use them. */
	@EventHandler(priority = EventPriority.MONITOR)
	public void onServerLoad(ServerLoadEvent event) {
		loadScripts();
	}

	private void loadScripts() {
		if (scriptsLoaded) return;
		scriptsLoaded = true;
		Bank bank = PlayerMoney.others.get();
		if (bank != null) getLogger().info("Scripts use the money of " + bank + ".");
		scripts.loadAll();
		getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
			if (!settings.reloadOnSave()) return;
			scripts.lookForChanges();
			texts.lookForChanges();
			if (pack.lookForChanges()) getServer().getScheduler().runTask(this, this::showPack);
		}, LOOK_TICKS, LOOK_TICKS);
	}

	private void readPack() {
		pack.read();
		showPack();
	}

	private void showPack() {
		pages.update();
		delivery.tellAll(getServer().getOnlinePlayers());
	}

	private void autosave() {
		if (Script.vars.isDirty()) save();
	}

	private void saveVariables(CommandSender who) {
		if (save()) who.sendMessage(Component.text("Saved the variables.", NamedTextColor.GREEN));
		else who.sendMessage(Component.text("The variables can't be saved. The console says why.", NamedTextColor.RED));
	}

	private boolean save() {
		try {
			keepBackup();
			Cooldown.forgetOld();
			Script.vars.save(variablesFile);
			return true;
		} catch (IOException | RuntimeException e) {
			getLogger().log(Level.SEVERE, "Can't save the variables", e);
			return false;
		}
	}

	/** When that doesn't work, the variables are still saved. */
	private void keepBackup() {
		try {
			backups.keep(variablesFile, LocalDate.now(), settings.backups());
		} catch (IOException e) {
			getLogger().log(Level.WARNING, "Can't make a backup of the variables", e);
		}
	}

	@Override
	public void onDisable() {
		if (scripts == null) return;
		// They're still online now, and nobody tells this plugin when they leave.
		getServer().getOnlinePlayers().forEach(Worlds::rememberWorld);
		scripts.unloadAll();
		Advancements.current.refreshNow();
		OwnBlocks.current.close();
		if (Script.vars.isDirty()) save();
		Discord.finish(LAST_WORDS);
		discordBots.close();
		pages.close();
		vscode.close();
		compiler.close();
	}
}
