package company.jace.discovery;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.client.gui.screens.Screen;

/**
 * Reads which page Poly+'s lobby is on, straight from the lobby: PolyPlusLobbyScreen keeps a
 * LobbyShell in its "lobby" field, and the shell's getPage() says Home, Multiplayer, Replays and
 * so on. The Discovery tab shows only on Multiplayer, and not while one of Poly+'s own dialogs
 * (edit server, direct connect, delete, accounts, the tour) is over it or the menus are hidden.
 * Poly+ 2.7.x (26.2 to 26.4) all have these; when a later Poly+ doesn't, this says "don't know"
 * (null) and Spy guesses as it did before.
 */
final class PolyPlusPage {
	private static final String[] BUSY_FLAGS = {"getDirectOpen", "getSetup", "getAccountsOpen", "getUiHidden"};
	private static final String[] BUSY_OBJECTS = {"getEditing", "getDeleting", "getTour"};
	private static final Map<Class<?>, Field> LOBBY = new ConcurrentHashMap<>();
	private static final Map<String, Method> METHODS = new ConcurrentHashMap<>();
	private static volatile boolean broken;

	private PolyPlusPage() {}

	/** True on the Servers page, false on any other page, null when it can't tell. */
	static Boolean onServers(Screen screen) {
		if (broken || !screen.getClass().getName().equals("org.polyfrost.polyplus.client.gui.PolyPlusLobbyScreen")) return null;
		try {
			Field field = LOBBY.computeIfAbsent(screen.getClass(), PolyPlusPage::lobbyField);
			Object shell = field.get(screen);
			if (shell == null) return false;
			Object page = call(shell, "getPage");
			if (!(page instanceof Enum<?> e) || !e.name().equals("Multiplayer")) return false;
			for (String flag : BUSY_FLAGS) {
				if (Boolean.TRUE.equals(callOrNull(shell, flag))) return false;
			}
			for (String getter : BUSY_OBJECTS) {
				if (callOrNull(shell, getter) != null) return false;
			}
			return true;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			broken = true;
			JaceDiscovery.LOG.warn("Couldn't read Poly+'s lobby page, guessing instead: {}", e.toString());
			return null;
		}
	}

	private static Field lobbyField(Class<?> type) {
		try {
			Field f = type.getDeclaredField("lobby");
			f.setAccessible(true);
			return f;
		} catch (NoSuchFieldException e) {
			throw new IllegalStateException(e);
		}
	}

	private static Method method(Object target, String name) {
		String key = target.getClass().getName() + "#" + name;
		Method m = METHODS.get(key);
		if (m != null) return m;
		try {
			m = target.getClass().getMethod(name);
			m.setAccessible(true);
			METHODS.put(key, m);
			return m;
		} catch (NoSuchMethodException e) {
			return null;
		}
	}

	private static Object call(Object target, String name) throws ReflectiveOperationException {
		Method m = method(target, name);
		if (m == null) throw new NoSuchMethodException(name);
		return m.invoke(target);
	}

	/** Like call, but a getter this Poly+ doesn't have just counts as "not busy". */
	private static Object callOrNull(Object target, String name) throws ReflectiveOperationException {
		Method m = method(target, name);
		return m == null ? null : m.invoke(target);
	}
}
