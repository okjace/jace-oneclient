package company.jace.menus;

import java.lang.reflect.Method;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;

/**
 * Jace Record, reached by name (company.jace.record.api.RecordApi), so Jace Menus works the
 * same without it.
 */
public final class RecordBridge {
	private static final String API = "company.jace.record.api.RecordApi";
	private static Class<?> api;
	private static boolean looked;

	private RecordBridge() {}

	private static Class<?> api() {
		if (!looked) {
			looked = true;
			if (FabricLoader.getInstance().isModLoaded("jace_record") || FabricLoader.getInstance().isModLoaded("jace-record")) {
				try {
					api = Class.forName(API);
				} catch (ClassNotFoundException | LinkageError e) {
					System.err.println("[Jace Menus] Jace Record is here but has no RecordApi: " + e);
				}
			}
		}
		return api;
	}

	public static boolean available() {
		return api() != null;
	}

	private static Object call(String name, Class<?>[] types, Object... args) {
		Class<?> type = api();
		if (type == null) {
			return null;
		}
		try {
			Method method = type.getMethod(name, types);
			return method.invoke(null, args);
		} catch (ReflectiveOperationException | LinkageError e) {
			System.err.println("[Jace Menus] couldn't call Jace Record's " + name + ": " + e);
			return null;
		}
	}

	public static boolean recording() {
		return Boolean.TRUE.equals(call("isRecording", new Class<?>[0]));
	}

	public static void toggle() {
		call("toggleRecording", new Class<?>[0]);
	}

	public static void openRecordings(Screen parent) {
		call("openRecordings", new Class<?>[] {Screen.class}, parent);
	}
}
