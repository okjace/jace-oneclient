package company.jace.record;

import org.polyfrost.oneconfig.api.hud.v1.HudManager;
import org.polyfrost.oneconfig.api.hud.v1.OneConfigHudWrapper;

/**
 * The recording indicator as a HUD element in OneConfig's HUD editor, where it can be moved, made
 * bigger or smaller, and switched off like OneClient's own HUD mods. Jace Record still draws it
 * (Indicator); this tells the editor where it is and how big, and takes back where it's put.
 * Only loaded when OneConfig is there (see OneConfigPage).
 */
final class RecordHud implements OneConfigHudWrapper {
	private static RecordHud instance;
	private String id = "jace_record_indicator";
	private String name = "Recording indicator";

	static void add() {
		if (instance != null) return;
		instance = new RecordHud();
		instance.register();
	}

	static boolean editorOpen() {
		return HudManager.INSTANCE != null && HudManager.INSTANCE.isEditorOpen();
	}

	@Override
	public String getId() {
		return id;
	}

	@Override
	public void setId(String id) {
		this.id = id;
	}

	@Override
	public String getName() {
		return name;
	}

	@Override
	public void setName(String name) {
		this.name = name;
	}

	@Override
	public String getModId() {
		return JaceRecord.ID;
	}

	@Override
	public float getX() {
		return Indicator.left();
	}

	@Override
	public void setX(float x) {
		RecordSettings.hudX = x;
		if (Float.isNaN(RecordSettings.hudY)) RecordSettings.hudY = Indicator.top();
	}

	@Override
	public float getY() {
		return Indicator.top();
	}

	@Override
	public void setY(float y) {
		RecordSettings.hudY = y;
		if (Float.isNaN(RecordSettings.hudX)) RecordSettings.hudX = Indicator.left();
	}

	@Override
	public float getScale() {
		return RecordSettings.hudScale;
	}

	@Override
	public void setScale(float scale) {
		if (Float.isFinite(scale)) RecordSettings.hudScale = Math.max(0.5f, Math.min(4, scale));
	}

	@Override
	public float getScaledWidth() {
		return Indicator.width() * RecordSettings.hudScale;
	}

	@Override
	public void setScaledWidth(float width) {
		// pulling its edge in the editor makes it bigger or smaller
		if (Indicator.width() > 0) setScale(width / Indicator.width());
	}

	@Override
	public float getScaledHeight() {
		return Indicator.HEIGHT * RecordSettings.hudScale;
	}

	@Override
	public void setScaledHeight(float height) {
		setScale(height / Indicator.HEIGHT);
	}

	@Override
	public boolean getHidden() {
		return !RecordSettings.showDot;
	}

	@Override
	public void setHidden(boolean hidden) {
		RecordSettings.showDot = !hidden;
	}

	@Override
	public boolean getSupportsScale() {
		return true;
	}

	@Override
	public void save() {
		RecordSettings.save();
	}
}
