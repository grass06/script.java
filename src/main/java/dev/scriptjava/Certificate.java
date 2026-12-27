package dev.scriptjava;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/**
 * What a web page needs for https.
 *
 * @param isOfficial whether it's from someone that browsers know. They warn about all others
 */
record Certificate(Path file, Path key, boolean isOfficial) {
	/** The most that Apple allows is 825. */
	private static final int DAYS = 800;
	/** So long before the end there's a new one. */
	private static final Duration REST = Duration.ofDays(30);
	private static final String NAME = "script.java";
	/** For a file that's gone in a moment. */
	private static final String PASSWORD = "script.java";

	/** The one that someone put there for an own domain, with the names that Let's Encrypt gives. Otherwise it's one that we make ourselves. */
	static Certificate in(Path folder) {
		Certificate official = new Certificate(folder.resolve("fullchain.pem"), folder.resolve("privkey.pem"), true);
		if (Files.exists(official.file) && Files.exists(official.key)) return official;
		return new Certificate(folder.resolve("certificate.pem"), folder.resolve("key.pem"), false);
	}

	/** Makes ours when it isn't there or almost too old. Until then it stays, because browsers remember it and don't warn each time. */
	void prepare() throws IOException, InterruptedException {
		if (!isOfficial && !isGood()) make(DAYS);
	}

	private boolean isGood() throws IOException {
		if (Files.notExists(key)) return false;
		try (InputStream content = Files.newInputStream(file)) {
			X509Certificate found = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(content);
			return found.getNotAfter().toInstant().isAfter(Instant.now().plus(REST));
		} catch (NoSuchFileException | CertificateException e) {
			return false;
		}
	}

	/** Java has a program for this. It writes one file, and VS Code wants two. */
	void make(int days) throws IOException, InterruptedException {
		Path both = file.resolveSibling("certificate.p12");
		try {
			Files.deleteIfExists(both);
			VsCodeFolder.run(new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair",
					"-alias", NAME, "-dname", "CN=" + NAME, "-ext", "SAN=DNS:" + NAME, "-ext", "EKU=serverAuth", "-keyalg", "EC", "-groupname", "secp256r1",
					"-validity", String.valueOf(days), "-keystore", both.toString(), "-storetype", "PKCS12", "-storepass", PASSWORD),
					"the certificate for https can't be made");
			KeyStore made = KeyStore.getInstance(both.toFile(), PASSWORD.toCharArray());
			// An old one never stays with a new key.
			Files.deleteIfExists(file);
			Files.deleteIfExists(key);
			Files.createFile(key);
			// Only for the one who runs the server.
			key.toFile().setReadable(false, false);
			key.toFile().setReadable(true, true);
			write(key, "PRIVATE KEY", made.getKey(NAME, PASSWORD.toCharArray()).getEncoded());
			write(file, "CERTIFICATE", made.getCertificate(NAME).getEncoded());
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		} finally {
			Files.deleteIfExists(both);
		}
	}

	private static void write(Path file, String name, byte[] content) throws IOException {
		String text = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(content);
		Files.writeString(file, "-----BEGIN " + name + "-----\n" + text + "\n-----END " + name + "-----\n");
	}
}
