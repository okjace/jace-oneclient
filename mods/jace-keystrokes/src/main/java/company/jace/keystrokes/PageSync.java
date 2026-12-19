package company.jace.keystrokes;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Objects;

import org.polyfrost.compose.render.PolyColor;

/**
 * Copies values between the OneConfig page's fields and Settings' fields of the same name
 * (PolyColor on the page, ARGB in Settings). Only loaded when OneConfig is there.
 */
final class PageSync {
	private PageSync() {}

	/** Settings -> page. */
	static void show(Class<?> page) {
		for (Field p : page.getDeclaredFields()) {
			Field s = settingsField(p);
			if (s == null) continue;
			try {
				Object value = s.get(null);
				p.set(null, p.getType() == PolyColor.class ? new PolyColor((Integer) value) : value);
			} catch (ReflectiveOperationException | ClassCastException e) {
				// a field that doesn't match: left as it is
			}
		}
	}

	/** Page -> Settings; true if something changed. */
	static boolean store(Class<?> page) {
		boolean changed = false;
		for (Field p : page.getDeclaredFields()) {
			Field s = settingsField(p);
			if (s == null) continue;
			try {
				Object value = p.get(null);
				if (value instanceof PolyColor color) value = color.getArgb();
				if (value != null && !Objects.equals(value, s.get(null))) {
					s.set(null, value);
					changed = true;
				}
			} catch (ReflectiveOperationException | IllegalArgumentException e) {
				// a field that doesn't match: left as it is
			}
		}
		return changed;
	}

	private static Field settingsField(Field p) {
		int m = p.getModifiers();
		if (!Modifier.isPublic(m) || !Modifier.isStatic(m) || Modifier.isFinal(m)) return null;
		for (Field s : Settings.fields()) {
			if (s.getName().equals(p.getName())) return s;
		}
		return null;
	}
}
