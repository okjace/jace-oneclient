package company.jace.socialhud;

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
