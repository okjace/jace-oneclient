package company.jace.servermods;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipFile;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Puts a checked jar in the game: through Hotwire, live, when Hotwire is there; otherwise into the
 * mods folder, for the next start.
 */
final class Install {
	private Install() {}

	enum Kind {
		/** Running now. */
		NOW,
		/** In, but the game must restart first. */
		RESTART,
		/** In; leave and rejoin the server (Hotwire reopened or left it). */
		REJOIN,
		/** Hotwire showed its first-time prompt; accept it, then try again. */
		HOTWIRE_PROMPT,
		FAILED
	}

	record Outcome(Kind kind, String message) {}

	static Path downloads() throws IOException {
		Path dir = FabricLoader.getInstance().getConfigDir().resolve("jace-server-mods").resolve("downloads");
		Files.createDirectories(dir);
		return dir;
	}

	static boolean hasHotwire() {
		return FabricLoader.getInstance().isModLoaded("hotwire");
	}

	/** Runs on the game thread; the future completes on whatever thread Hotwire answers on. */
	static CompletableFuture<Outcome> install(Path jar, Offer.ModOffer mod) {
		if (hasHotwire()) {
			try {
				return HotwireInstall.install(jar, () -> toModsFolder(jar, mod));
			} catch (LinkageError e) {
				// a Hotwire without this API: fall back to the mods folder
				JaceServerMods.LOG.warn("Hotwire's API isn't usable ({}); putting {} in the mods folder", e.toString(), mod.name());
			}
		}
		return CompletableFuture.completedFuture(toModsFolder(jar, mod));
	}

	/** Without Hotwire: a new file in the mods folder, loaded at the next start. Never writes over a file. */
	static Outcome toModsFolder(Path jar, Offer.ModOffer mod) {
		try {
			Path mods = modsFolder();
			Files.createDirectories(mods);
			Path target = mods.resolve(mod.file());
			for (int n = 2; Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS); n++) {
				if (Files.isRegularFile(target) && sha256(target).equals(mod.sha256())) {
					return new Outcome(Kind.RESTART, "It's in your mods folder.");
				}
				target = mods.resolve(mod.file().replaceFirst("(?i)\\.jar$", "") + "-" + n + ".jar");
			}
			try {
				Files.copy(jar, target);
			} catch (FileAlreadyExistsException e) {
				return new Outcome(Kind.FAILED, "A file with its name is already in the mods folder.");
			}
			return new Outcome(Kind.RESTART, hasHotwire()
					? "Hotwire couldn't take it, so it's in your mods folder."
					: "Hotwire isn't installed, so it goes in when the game starts again.");
		} catch (IOException e) {
			return new Outcome(Kind.FAILED, "Couldn't put it in the mods folder: " + e.getMessage());
		}
	}

	static Path modsFolder() {
		String set = System.getProperty("fabric.modsFolder");
		if (set != null && !set.isBlank()) return Path.of(set);
		return FabricLoader.getInstance().getGameDir().resolve("mods");
	}

	static String sha256(Path file) throws IOException {
		try (InputStream in = Files.newInputStream(file)) {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] buffer = new byte[65536];
			for (int n; (n = in.read(buffer)) > 0;) digest.update(buffer, 0, n);
			return HexFormat.of().formatHex(digest.digest());
		} catch (NoSuchAlgorithmException e) {
			throw new IOException(e);
		}
	}

	/** Null when the file is the jar the server described, else what's wrong. */
	static String check(Path file, Offer.ModOffer mod) {
		try {
			if (!sha256(file).equals(mod.sha256())) {
				return "The download doesn't match the server's checksum, so it was thrown away.";
			}
			try (ZipFile zip = new ZipFile(file.toFile())) {
				if (zip.getEntry("fabric.mod.json") == null) return "That file isn't a Fabric mod.";
			}
			return null;
		} catch (IOException e) {
			return "Couldn't read the download: " + e.getMessage();
		}
	}
}
