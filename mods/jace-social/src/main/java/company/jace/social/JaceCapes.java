package company.jace.social;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Constructor;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import javax.imageio.ImageIO;

/**
 * Capes people uploaded to Jace Social (Settings, My profile, on the website), on them in game.
 * Poly+ draws them: when Poly+ decides which cape someone wears (CapeResolver.decide), a player
 * with a Jace Social cape gets it, as a Poly+ cape picture (CachedCape). Who has one comes from
 * Jace Social through the launcher (GET /social/cosmetics); the pictures come from Jace Social's
 * storage.
 */
final class JaceCapes {
	private JaceCapes() {}

	private static final String PKG = "org.polyfrost.polyplus.client.cosmetics.";
	/** Asked again after this long, so a new or removed cape shows up */
	private static final long FRESH_MS = 5 * 60_000;
	private static final long FAILED_MS = 60_000;
	private static final int MAX_BYTES = 1024 * 1024;
	private static final int BATCH = 100;
	/** Poly+ numbers its own capes from 1 */
	private static final AtomicInteger IDS = new AtomicInteger(1_900_000_000);

	private record Entry(long checked, String url, Object cape) {}

	private static final Map<String, Entry> CAPES = new ConcurrentHashMap<>();
	private static final Set<String> WANTED = ConcurrentHashMap.newKeySet();
	private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> {
		Thread thread = new Thread(r, "Jace Social capes");
		thread.setDaemon(true);
		return thread;
	});
	private static final HttpClient HTTP = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(5))
		.followRedirects(HttpClient.Redirect.NORMAL)
		.build();

	private static Object other;
	private static Constructor<?> texture;
	private static Constructor<?> cachedCape;

	/** CapeResolver.decide(target, vanilla, cache): our cape, or PASS for Poly+'s choice. */
	static Object decide(Object target, Object cache) {
		if (!Link.available()) {
			return Hooks.PASS;
		}
		Object id = Kt.call(target, "getId");
		if (!(id instanceof UUID uuid) || (uuid.getMostSignificantBits() == 0 && uuid.getLeastSignificantBits() == 0)) {
			return Hooks.PASS;
		}
		String key = plain(uuid.toString());
		Entry entry = CAPES.get(key);
		long now = System.currentTimeMillis();
		// a picture that didn't load is tried again sooner
		long fresh = entry != null && entry.url() != null && entry.cape() == null ? FAILED_MS : FRESH_MS;
		if (entry == null || now - entry.checked() > fresh) {
			WANTED.add(key);
		}
		if (entry == null || entry.cape() == null) {
			return Hooks.PASS;
		}
		Object location = Kt.call(entry.cape(), "asResource");
		if (location == null) {
			return Hooks.PASS;
		}
		try {
			Kt.call(cache, "settle$org_polyfrost_polyplus", otherProvider(), textureLook(location));
			return Boolean.TRUE;
		} catch (ReflectiveOperationException | RuntimeException e) {
			JaceSocial.LOG.debug("[Jace Social] cape for {}: {}", key, e.toString());
			return Hooks.PASS;
		}
	}

	private static String plain(String id) {
		return id.replace("-", "").toLowerCase(Locale.ROOT);
	}

	private static Object otherProvider() throws ReflectiveOperationException {
		if (other == null) {
			other = Kt.type(PKG + "capes.CapeProvider").getField("OTHER").get(null);
		}
		return other;
	}

	private static Object textureLook(Object location) throws ReflectiveOperationException {
		if (texture == null) {
			texture = Kt.type(PKG + "capes.CapeLook$Texture").getConstructor(location.getClass(), boolean.class);
		}
		return texture.newInstance(location, false);
	}

	/** From JaceSocial's loop: who's wanted gets looked up (in batches, off the game's threads). */
	static void tick() {
		if (WANTED.isEmpty() || !Link.available()) {
			return;
		}
		List<String> batch = new ArrayList<>();
		for (String key : WANTED) {
			batch.add(key);
			if (batch.size() == BATCH) {
				break;
			}
		}
		batch.forEach(WANTED::remove);
		long now = System.currentTimeMillis();
		for (String key : batch) {
			// asked now: not asked again until it's stale
			Entry old = CAPES.get(key);
			CAPES.put(key, new Entry(now, old == null ? null : old.url(), old == null ? null : old.cape()));
		}
		WORK.execute(() -> lookUp(batch));
	}

	private static void lookUp(List<String> batch) {
		JsonObject capes;
		try {
			capes = Link.get("/social/cosmetics?players=" + String.join(",", batch)).getAsJsonObject("capes");
		} catch (Link.LinkException | RuntimeException e) {
			JaceSocial.LOG.debug("[Jace Social] capes: {}", e.toString());
			return;
		}
		boolean changed = false;
		for (String key : batch) {
			JsonElement value = capes == null ? null : capes.get(key);
			String url = value != null && value.isJsonPrimitive() ? value.getAsString() : null;
			Entry old = CAPES.get(key);
			if (url == null) {
				if (old != null && old.cape() != null) {
					changed = true;
				}
				CAPES.put(key, new Entry(System.currentTimeMillis(), null, null));
				continue;
			}
			if (old != null && url.equals(old.url()) && old.cape() != null) {
				continue;
			}
			Object cape = load(key, url);
			CAPES.put(key, new Entry(System.currentTimeMillis(), url, cape));
			changed |= cape != null;
		}
		if (changed) {
			try {
				// Poly+ decides everyone's cape again
				Kt.call(Kt.type(PKG + "CapeResolver"), "invalidate");
			} catch (RuntimeException e) {
				JaceSocial.LOG.debug("[Jace Social] capes: {}", e.toString());
			}
		}
	}

	/** The picture as a Poly+ cape: a 2:1 texture, or 2:1 frames stacked for an animated one */
	private static Object load(String key, String url) {
		try {
			URI uri = URI.create(url);
			if (!"https".equals(uri.getScheme())) {
				return null;
			}
			HttpResponse<byte[]> response = HTTP.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15)).GET().build(),
				HttpResponse.BodyHandlers.ofByteArray());
			byte[] bytes = response.body();
			if (response.statusCode() != 200 || bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
				return null;
			}
			BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
			if (image == null) {
				return null;
			}
			int width = image.getWidth();
			int frameHeight = width / 2;
			if (width < 64 || width > 2048 || frameHeight == 0 || image.getHeight() % frameHeight != 0) {
				return null;
			}
			int frames = Math.max(1, Math.min(16, image.getHeight() / frameHeight));
			if (image.getType() != BufferedImage.TYPE_INT_ARGB) {
				BufferedImage argb = new BufferedImage(width, image.getHeight(), BufferedImage.TYPE_INT_ARGB);
				argb.getGraphics().drawImage(image, 0, 0, null);
				image = argb;
			}
			boolean translucent = (Boolean) Kt.call(Kt.type(PKG + "CachedCapeKt"), "hasPartialAlpha", image);
			if (cachedCape == null) {
				cachedCape = Kt.type(PKG + "CachedCape").getConstructor(int.class, BufferedImage.class, int.class,
					long.class, boolean.class, BufferedImage.class, String.class);
			}
			return cachedCape.newInstance(IDS.incrementAndGet(), image, frames, 100L, translucent, null, "jace_social_" + key);
		} catch (Exception e) {
			JaceSocial.LOG.debug("[Jace Social] couldn't load {}'s cape: {}", key, e.toString());
			return null;
		}
	}
}
