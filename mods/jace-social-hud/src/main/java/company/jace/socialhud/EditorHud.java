package company.jace.socialhud;

import java.lang.reflect.Method;
import java.util.List;

import org.polyfrost.oneconfig.api.hud.v1.OneConfigHudWrapper;

import net.minecraft.client.Minecraft;

/**
 * One panel as OneConfig's HUD editor sees it: OneConfig moves it (x, y, in GUI pixels),
 * resizes it (its width sets the size) and switches it off; this mod still draws it, and keeps
 * those in config/jace-social-hud.json.
 */
final class EditorHud implements OneConfigHudWrapper {
	private final Element element;
	private String id;
	private String name;

	EditorHud(Element element) {
		this.element = element;
		this.id = element.id;
		this.name = element.name;
	}

	private static int guiWidth() {
		return Minecraft.getInstance().getWindow().getGuiScaledWidth();
	}

	private static int guiHeight() {
		return Minecraft.getInstance().getWindow().getGuiScaledHeight();
	}

	/** OneConfig's own HUD for this panel (found in HudManager.instances()), checked each second. */
	private Object hud;
	private long nextLook;
	private boolean lookFailed;
	private boolean everFound;
	private long firstLook;

	/** Not deleted in the editor, and not hidden there or by its visibility key. */
	boolean shownByOneConfig() {
		if (lookFailed) return true;
		try {
			long now = System.currentTimeMillis();
			if (now >= nextLook) {
				nextLook = now + 1000;
				hud = null;
				if (firstLook == 0) firstLook = now;
				Class<?> manager = Class.forName("org.polyfrost.oneconfig.api.hud.v1.HudManager", true, EditorHud.class.getClassLoader());
				for (Object each : (List<?>) manager.getMethod("instances").invoke(null)) {
					try {
						Method wrapper = each.getClass().getMethod("getWrapper");
						wrapper.setAccessible(true);
						if (wrapper.invoke(each) == this) {
							hud = each;
							break;
						}
					} catch (NoSuchMethodException e) {
						// another kind of HUD
					}
				}
			}
			if (hud == null) {
				// never found: this OneConfig keeps its HUDs elsewhere, so don't hide on its account
				if (!everFound && System.currentTimeMillis() - firstLook > 10_000) lookFailed = true;
				return everFound ? false : lookFailed; // deleted in the HUD editor
			}
			everFound = true;
			Method hidden = hud.getClass().getMethod("getEffectivelyHidden");
			hidden.setAccessible(true);
			return !(Boolean) hidden.invoke(hud);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			lookFailed = true;
			return true;
		}
	}

	@Override public String getId() { return id; }
	@Override public void setId(String id) { this.id = id; }
	@Override public String getName() { return name; }
	@Override public void setName(String name) { this.name = name; }
	@Override public String getModId() { return "jace_social_hud"; }

	@Override
	public float getX() {
		return element.left(guiWidth(), guiHeight());
	}

	@Override
	public void setX(float x) {
		element.place(x, getY());
	}

	@Override
	public float getY() {
		return element.top(guiWidth(), guiHeight());
	}

	@Override
	public void setY(float y) {
		element.place(getX(), y);
	}

	@Override
	public float getScale() {
		return element.scale();
	}

	@Override
	public void setScale(float scale) {
		element.setScale(Math.max(0.5f, Math.min(3f, scale)));
	}

	@Override
	public float getScaledWidth() {
		return element.width * element.scale();
	}

	@Override
	public void setScaledWidth(float width) {
		if (element.width > 0) setScale(width / element.width);
	}

	@Override
	public float getScaledHeight() {
		return element.height * element.scale();
	}

	@Override
	public void setScaledHeight(float height) {
		// the width sets the size; the height follows it
	}

	@Override
	public boolean getHidden() {
		return !element.on();
	}

	@Override
	public void setHidden(boolean hidden) {
		element.setOn(!hidden);
	}

	@Override
	public void save() {
		Settings.save();
	}

	@Override
	public void onDragEnd() {
		Settings.save();
	}
}
