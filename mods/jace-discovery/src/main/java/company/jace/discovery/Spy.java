package company.jace.discovery;

import java.lang.ref.WeakReference;

import net.minecraft.client.gui.screens.Screen;

/**
 * Works out when Poly+'s server list is on screen. Poly+ draws its lobby (and its Play page with
 * Singleplayer and Multiplayer) itself, so there is no Minecraft screen to look for. What it does
 * do is use Minecraft's own server list: it loads servers.dat, makes the servers in it and pings
 * them. The mixins tell this class each time that happens; when the call came from Poly+'s code,
 * the screen open then is showing Poly+'s server list. Loading the worlds list (Singleplayer)
 * from Poly+ means the server list was left.
 */
public final class Spy {
	private static final String POLYPLUS = "org.polyfrost.polyplus.";
	private static final StackWalker WALKER = StackWalker.getInstance();

	private static volatile WeakReference<Screen> serversOn = new WeakReference<>(null);
	private static volatile long lastServers;
	private static volatile long lastTick;
	private static volatile long lastWorlds;
	private static volatile boolean logged;

	private Spy() {}

	/** The first class of Poly+'s on the way to this call, or null when Poly+ didn't make it. */
	private static String polyPlusCaller() {
		return WALKER.walk(frames -> frames.limit(40)
			.map(StackWalker.StackFrame::getClassName)
			.filter(name -> name.startsWith(POLYPLUS))
			.findFirst()
			.orElse(null));
	}

	/** Minecraft's server list was loaded, a server made or pinged. */
	public static void servers(String what) {
		try {
			String caller = polyPlusCaller();
			if (caller == null) return;
			Screen screen = Mc.screen();
			if (screen == null) return;
			lastServers = System.currentTimeMillis();
			serversOn = new WeakReference<>(screen);
			if (!logged) {
				logged = true;
				JaceDiscovery.LOG.info("Poly+'s server list found: {} from {} on {}", what, caller, screen.getClass().getName());
			}
		} catch (RuntimeException | LinkageError e) {
			// never get in the way of the server list itself
		}
	}

	/** Minecraft's server pinger was ticked (a server list does this while it's open). */
	public static void tick() {
		try {
			if (polyPlusCaller() != null) lastTick = System.currentTimeMillis();
		} catch (RuntimeException | LinkageError e) {
			// as above
		}
	}

	/** Minecraft's worlds list was loaded. */
	public static void worlds() {
		try {
			if (polyPlusCaller() != null) lastWorlds = System.currentTimeMillis();
		} catch (RuntimeException | LinkageError e) {
			// as above
		}
	}

	/** Poly+'s server list is showing on this screen now. */
	static boolean serversShowing(Screen screen) {
		if (screen == null) return false;
		Boolean page = PolyPlusPage.onServers(screen);
		if (page != null) return page;
		String name = screen.getClass().getName();
		if (name.startsWith(POLYPLUS)) {
			String simple = screen.getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT);
			if (simple.contains("server") || simple.contains("multiplayer")) return true;
		}
		if (serversOn.get() != screen) return false;
		long now = System.currentTimeMillis();
		// while Poly+ ticks the pinger, the list is open as long as the ticks keep coming
		if (lastTick >= lastServers - 1000 && lastTick > 0) return now - lastTick < 1500;
		return lastServers > lastWorlds;
	}
}
