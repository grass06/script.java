package dev.scriptjava;

import com.sun.management.OperatingSystemMXBean;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * What /script vscode does: VS Code runs next to the server and shows the scripts on a web page. It's a program of its own, so the game
 * doesn't wait for it, and it goes off together with the server.
 */
final class VsCode {
	/** Starts a program. */
	interface Programs {
		Process start(ProcessBuilder program) throws IOException;
	}

	/** When nobody has it open for so long, it goes off. */
	static final Duration ALONE = Duration.ofMinutes(30);
	/** For VS Code and the part that knows Java. */
	private static final long NEEDED_MEMORY = 1_500_000_000;
	private static final Duration START_TIME = Duration.ofMinutes(1);
	private static final Duration ANSWER_TIME = Duration.ofSeconds(5);
	private static final Duration STOP_TIME = Duration.ofSeconds(5);
	private static final String ANYWAY = "anyway";
	private static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
	private static final int PASSWORD_LENGTH = 24;

	private final VsCodeFolder folder;
	private final Platform platform;
	private final Settings settings;
	private final LongSupplier freeMemory;
	private final Programs programs;
	private final ServerAddress address;
	/** Null when it's off. Only for the main thread. */
	private Run now;

	/** @param freeMemory in bytes */
	VsCode(VsCodeFolder folder, Platform platform, Settings settings, LongSupplier freeMemory, Programs programs, ServerAddress address) {
		this.folder = folder;
		this.platform = platform;
		this.settings = settings;
		this.freeMemory = freeMemory;
		this.programs = programs;
		this.address = address;
	}

	/** @param typed what comes after /script vscode */
	void run(String typed, CommandSender who) {
		switch (typed.toLowerCase(Locale.ROOT)) {
			case "" -> open(false, who);
			case ANYWAY -> open(true, who);
			case "stop" -> {
				if (now == null) {
					send(who, NamedTextColor.YELLOW, "VS Code isn't on.");
					return;
				}
				List<ProcessHandle> left = now.stop();
				now = null;
				Thread.startVirtualThread(() -> end(left));
				send(who, NamedTextColor.GREEN, "VS Code is off.");
			}
			default -> send(who, NamedTextColor.RED, "Use /script vscode to open VS Code on a web page, and /script vscode stop to turn it off.");
		}
	}

	private void open(boolean anyway, CommandSender who) {
		String host = WebPages.host(settings.webAddress(), who instanceof Player player ? player.getVirtualHost() : null);
		if (now != null) {
			Run run = now;
			if (run.isReady) Thread.startVirtualThread(() -> run.show(who, host));
			else send(who, NamedTextColor.GRAY, "VS Code is on its way. The link comes when it's there.");
			return;
		}
		int port = settings.vscodePort();
		String problem = folder.problem() != null ? folder.problem()
				: port < 1 || port > 65535 ? "vscode-port in config.yml has to be the number of a port, like 8080." : null;
		if (problem != null) {
			send(who, NamedTextColor.RED, problem);
			return;
		}
		long free = Math.max(0, freeMemory.getAsLong());
		if (free < NEEDED_MEMORY && !anyway) {
			send(who, NamedTextColor.RED, "VS Code needs " + gigabytes(NEEDED_MEMORY) + " of memory, and when Minecraft takes all that it may, only "
					+ gigabytes(free) + " are left. Give the server more, or Minecraft less (-Xmx).");
			send(who, NamedTextColor.YELLOW, "/script vscode " + ANYWAY + " starts it even so. When the memory isn't enough, VS Code goes off, and not Minecraft.");
			return;
		}
		now = new Run(port, who, host);
		now.thread.start();
	}

	private static String gigabytes(long bytes) {
		return String.format(Locale.ROOT, "%.1f GB", bytes / 1e9);
	}

	/** For when the server stops. This waits until VS Code is off. */
	void close() {
		if (now == null) return;
		end(now.stop());
		now = null;
	}

	/** Waits until these programs are off. When one doesn't want to, it has to. */
	private static void end(List<ProcessHandle> programs) {
		long end = System.nanoTime() + STOP_TIME.toNanos();
		while (programs.stream().anyMatch(ProcessHandle::isAlive)) {
			if (System.nanoTime() > end) {
				programs.forEach(ProcessHandle::destroyForcibly);
				return;
			}
			try {
				Thread.sleep(20);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				end = 0;
			}
		}
	}

	/** How many bytes nobody needs, also when Minecraft takes all that it may. This only works on Linux. */
	static long freeMemory() {
		try {
			long own = inFile(Path.of("/proc/self/status"), "VmRSS");
			long mostOwn = Runtime.getRuntime().maxMemory() + ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage().getCommitted();
			// Many servers only get a part of the computer.
			long all = ((OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize();
			return Math.min(all - own, inFile(Path.of("/proc/meminfo"), "MemAvailable")) - Math.max(0, mostOwn - own);
		} catch (IOException | RuntimeException e) {
			// Nobody knows it, so it just has to try.
			return Long.MAX_VALUE;
		}
	}

	/** @param name what stands in front of the number, which is in kB */
	private static long inFile(Path file, String name) throws IOException {
		try (Stream<String> lines = Files.lines(file)) {
			return 1024 * Long.parseLong(lines.filter(line -> line.startsWith(name + ":")).findFirst().orElseThrow().replaceAll("\\D", ""));
		}
	}

	private static String newPassword() {
		return new SecureRandom().ints(PASSWORD_LENGTH, 0, LETTERS.length()).mapToObj(i -> LETTERS.substring(i, i + 1)).collect(Collectors.joining());
	}

	/** From the command until it's off again. */
	private final class Run {
		private final int port;
		private final CommandSender starter;
		/** How the starter reaches the server, or null. */
		private final String host;
		/** Another one each time, so that nobody comes in with an old link. */
		private final String password = newPassword();
		private final Thread thread = Thread.ofVirtual().name("VS Code").unstarted(this::work);
		private Process program;
		private boolean isOver;
		/** Only for the main thread. */
		private boolean isReady;

		Run(int port, CommandSender starter, String host) {
			this.port = port;
			this.starter = starter;
			this.host = host;
		}

		private void work() {
			try {
				List<ProcessHandle> old = folder.programs();
				old.forEach(ProcessHandle::destroy);
				end(old);
				checkPort();
				folder.prepare(text -> tell(NamedTextColor.GRAY, text));
				tell(NamedTextColor.GRAY, "VS Code starts...");
				start();
				awaitStart();
				ifItsStillOn(() -> isReady = true);
				show(starter, host);
				while (!program.waitFor(1, TimeUnit.SECONDS)) lookForNewFolders();
				int code = program.exitValue();
				ifItsStillOn(() -> {
					now = null;
					if (code == 0) platform.log(Level.INFO, "VS Code is off, because nobody had it open for " + ALONE.toMinutes() + " minutes.", null);
					else platform.log(Level.WARNING, "VS Code stopped with error " + code + ". There's more in vscode/log.txt.", null);
				});
			} catch (IOException | InterruptedException | RuntimeException e) {
				ifItsStillOn(() -> {
					stop();
					now = null;
					send(starter, NamedTextColor.RED, "Can't start VS Code: " + (e instanceof WebException || e instanceof IllegalStateException ? e.getMessage() : e));
				});
			}
		}

		/** Runs this on the main thread, but not when someone turned it off. */
		private void ifItsStillOn(Runnable body) {
			synchronized (this) {
				if (isOver) return;
			}
			platform.runSync(() -> {
				if (now == this) body.run();
			});
		}

		private void tell(TextColor color, String text) {
			ifItsStillOn(() -> send(starter, color, text));
		}

		private void checkPort() {
			try (ServerSocket _ = new ServerSocket(port)) {
				// It's free, and VS Code can have it in a moment.
			} catch (IOException e) {
				throw new IllegalStateException("the port " + port + " doesn't work (" + e.getMessage()
						+ "). Set vscode-port in config.yml to another one that your host opened, and use /script reload all.");
			}
		}

		private synchronized void start() throws IOException, InterruptedException {
			if (isOver) throw new InterruptedException();
			program = programs.start(folder.program(port, password));
		}

		private void awaitStart() throws IOException, InterruptedException {
			for (long end = System.nanoTime() + START_TIME.toNanos(); System.nanoTime() < end;) {
				if (program.waitFor(100, TimeUnit.MILLISECONDS)) throw new IllegalStateException(lastWords() + ". There's more in vscode/log.txt.");
				if (answers()) return;
			}
			throw new IllegalStateException("it takes too long. Maybe vscode/log.txt says why.");
		}

		/** This is without https, so it only says that we should use that. But then it's there. */
		private boolean answers() {
			try {
				HttpURLConnection question = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + "/healthz").toURL().openConnection(Proxy.NO_PROXY);
				question.setInstanceFollowRedirects(false);
				question.setConnectTimeout((int) ANSWER_TIME.toMillis());
				question.setReadTimeout((int) ANSWER_TIME.toMillis());
				return question.getResponseCode() < 400;
			} catch (IOException e) {
				return false;
			}
		}

		private String lastWords() throws IOException {
			String error = "it stopped with error " + program.exitValue();
			if (Files.notExists(folder.log())) return error;
			// It writes the time in front of it.
			return Files.readAllLines(folder.log()).stream().filter(line -> !line.isBlank()).reduce((_, last) -> last).orElse(error).replaceFirst("^\\[[^]]*] error +", "");
		}

		private void lookForNewFolders() {
			try {
				folder.writeSettings();
			} catch (IOException | UncheckedIOException e) {
				// Someone just moved or deleted something. The next time it works.
			}
		}

		/** @return the programs that need a moment. The part that knows Java is one of its own */
		synchronized List<ProcessHandle> stop() {
			isOver = true;
			thread.interrupt();
			if (program == null) return List.of();
			List<ProcessHandle> all = Stream.concat(Stream.of(program.toHandle()), program.descendants()).toList();
			all.forEach(ProcessHandle::destroy);
			return all;
		}

		/**
		 * Finding the address can take a few seconds, so this isn't for the main thread.
		 *
		 * @param host how this one reaches the server, or null
		 */
		void show(CommandSender who, String host) {
			boolean isOfficial = folder.certificate().isOfficial();
			// An official certificate is for the name, and ours isn't for any.
			String shown = isOfficial ? host : address.numbers(host);
			ifItsStillOn(() -> {
				String link = "https://" + (shown == null ? "ADDRESS" : shown) + ":" + port + "/login#" + password;
				if (who instanceof Player && shown != null) {
					who.sendMessage(AdminCommand.clickable("Click here to open VS Code.", ClickEvent.openUrl(link), "It opens in your browser").color(NamedTextColor.YELLOW));
				} else {
					send(who, NamedTextColor.YELLOW, "VS Code is on " + link
							+ (shown != null ? "" : " with the address of your server for ADDRESS" + (isOfficial ? "." : ", as numbers like 203.0.113.7.")));
				}
				if (!isOfficial) {
					send(who, NamedTextColor.GRAY, "Your browser warns you first, because your server made the certificate for https itself."
							+ " Click on Advanced there, and then on Continue or Proceed.");
				}
				send(who, NamedTextColor.GRAY, "Only for you: with this link, anyone can change your scripts. When the page doesn't open, your host has to open the port "
						+ port + ", or set vscode-port in config.yml to one that's open.");
			});
		}
	}

	private static void send(CommandSender who, TextColor color, String text) {
		who.sendMessage(Component.text(text, color));
	}
}
