package company.jace.socialhud;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * One panel on screen (friends online, party, call): a title and some lines, drawn in
 * OneClient's look. It fades in when it has something to show and out when it hasn't, and
 * keeps its last lines while fading, so it never blinks. With OneConfig its place, size and
 * whether it's on come from OneConfig's HUD editor (HudEditor), which also gets a sample of
 * it to move while nothing is there.
 */
abstract class Element {
	/** One line: words, their color, and a dot before them (0: none). */
	record Line(String text, int color, int dot) {}

	final String id;
	final String name;
	private List<Line> shown = List.of();
	private String shownTitle = "";
	private float alpha;
	private long lastFrame;
	/** The size last drawn, unscaled (for OneConfig's editor box). */
	int width = 90, height = 30;

	Element(String id, String name) {
		this.id = id;
		this.name = name;
	}

	abstract String title();

	/** What to show now; empty for nothing. */
	abstract List<Line> lines();

	/** A made-up example, for the HUD editor. */
	abstract List<Line> sample();

	abstract boolean on();

	abstract void setOn(boolean on);

	abstract float x();

	abstract float y();

	abstract float scale();

	abstract void place(float x, float y);

	abstract void setScale(float scale);

	/** Where it goes when it hasn't been moved. */
	abstract float defaultX(int guiWidth, int guiHeight);

	abstract float defaultY(int guiWidth, int guiHeight);

	float left(int guiWidth, int guiHeight) {
		float x = x() < 0 ? defaultX(guiWidth, guiHeight) : x();
		return Math.max(0, Math.min(guiWidth - width * scale(), x));
	}

	float top(int guiWidth, int guiHeight) {
		float y = y() < 0 ? defaultY(guiWidth, guiHeight) : y();
		return Math.max(0, Math.min(guiHeight - height * scale(), y));
	}

	void draw(GuiGraphicsExtractor g) {
		long now = System.nanoTime();
		float seconds = lastFrame == 0 ? 0 : Math.min(0.1f, (now - lastFrame) / 1e9f);
		lastFrame = now;

		boolean editing = HudEditor.editing();
		boolean allowed = Settings.enabled && on() && HudEditor.visible(this);
		List<Line> lines = !allowed ? List.of() : editing ? sample() : lines();
		boolean want = !lines.isEmpty();
		if (want) {
			shown = lines;
			shownTitle = title();
		}
		alpha = editing || !allowed ? (want ? 1f : 0f) : Math.max(0f, Math.min(1f, alpha + (want ? seconds * 6f : -seconds * 4f)));
		if (alpha <= 0f || shown.isEmpty()) return;

		Font font = Minecraft.getInstance().font;
		int w = font.width(shownTitle);
		for (Line line : shown) w = Math.max(w, font.width(line.text()) + (line.dot() != 0 ? 9 : 0));
		w += Look.PAD * 2;
		int h = Look.PAD * 2 + Look.LINE + 3 + shown.size() * Look.LINE - 2;
		width = w;
		height = h;

		float scale = Math.max(0.5f, Math.min(3f, scale()));
		float x = left(g.guiWidth(), g.guiHeight()), y = top(g.guiWidth(), g.guiHeight());
		g.pose().pushMatrix();
		g.pose().translate(Math.round(x), Math.round(y));
		g.pose().scale(scale, scale);
		Look.round(g, 0, 0, w, h, 4, Look.panel(Look.NAVY, alpha));
		Look.text(g, font, shownTitle, Look.PAD, Look.PAD, Look.fade(Look.ACCENT, alpha));
		int ly = Look.PAD + Look.LINE;
		g.fill(Look.PAD, ly, w - Look.PAD, ly + 1, Look.fade(Look.HOVERED, alpha));
		ly += 3;
		for (Line line : shown) {
			int tx = Look.PAD;
			if (line.dot() != 0) {
				Look.dot(g, tx, ly + 2, Look.fade(line.dot(), alpha));
				tx += 9;
			}
			Look.text(g, font, line.text(), tx, ly, Look.fade(line.color(), alpha));
			ly += Look.LINE;
		}
		g.pose().popMatrix();
	}

	/** Names as lines, "and N more" past the most shown. */
	static List<Line> names(List<String> names, int dot) {
		int max = Math.max(1, Math.round(Settings.maxShown));
		List<Line> lines = new ArrayList<>();
		for (int i = 0; i < Math.min(names.size(), max); i++) lines.add(new Line(names.get(i), Look.TEXT, dot));
		if (names.size() > max) lines.add(new Line("and " + (names.size() - max) + " more", Look.MUTED, 0));
		return lines;
	}
}
