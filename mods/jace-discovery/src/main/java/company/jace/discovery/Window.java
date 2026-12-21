package company.jace.discovery;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * A Server Discovery window in OneClient's look: a navy rounded panel with a title. The panel is
 * drawn under the widgets (text boxes sit on it) and the buttons over them. Buttons work even
 * when another mod takes the click first (see Pointer).
 */
abstract class Window extends Screen {
	protected record Hit(String label, int x, int y, int w, int h, Runnable action) {
		boolean contains(double mx, double my) {
			return Look.over(mx, my, x, y, w, h);
		}
	}

	protected static final int PAD = 12;

	protected final Screen parent;
	private final Pointer pointer = new Pointer();
	protected final List<Hit> hits = new ArrayList<>();
	private final long opened = System.nanoTime();
	/** The panel, worked out by layout(). */
	protected int left, top, pw, ph;

	Window(String title, Screen parent) {
		super(Component.literal(title));
		this.parent = parent;
	}

	/** Sets left, top, pw and ph for this.width and this.height. */
	protected abstract void layout();

	/** Under the widgets, after the panel and title. */
	protected void back(GuiGraphicsExtractor g, float in) {}

	/** Over the widgets: the text and buttons. */
	protected abstract void front(GuiGraphicsExtractor g, double mx, double my, float in);

	protected String subtitle() {
		return "";
	}

	protected float in() {
		float t = Math.min(1, (System.nanoTime() - opened) / 180_000_000f);
		return 1 - (1 - t) * (1 - t);
	}

	@Override
	protected void init() {
		layout();
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics) {
		super.extractBackground(graphics);
		layout();
		float in = in();
		Look.panel(graphics, left, top, pw, ph, in);
		graphics.text(this.font, clip(this.title.getString(), pw - PAD * 2), left + PAD, top + PAD, Look.fade(Look.TEXT, in), false);
		back(graphics, in);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		hits.clear();
		double mx = Pointer.x();
		double my = Pointer.y();
		float in = in();
		String sub = subtitle();
		if (!sub.isEmpty()) {
			graphics.text(this.font, clip(sub, pw - PAD * 2), left + PAD, top + PAD + 12, Look.fade(subtitleColor(), in), false);
		}
		front(graphics, mx, my, in);
		if (pointer.poll() == Pointer.MISSED_PRESS) missedPress(mx, my);
	}

	protected int subtitleColor() {
		return Look.DIM;
	}

	/** A flat button; off buttons do nothing. */
	protected void button(GuiGraphicsExtractor g, String label, int x, int y, int w, int kind, double mx, double my,
			float in, Runnable action) {
		Look.button(g, this.font, label, x, y, w, 18, mx, my, kind, in);
		if (action != null && kind != Look.OFF_KIND) hits.add(new Hit(label, x, y, w, 18, action));
	}

	protected String clip(String text, int width) {
		if (text == null || width <= 0) return "";
		if (this.font.width(text) <= width) return text;
		return this.font.plainSubstrByWidth(text, Math.max(0, width - this.font.width("…"))) + "…";
	}

	// ---- input ----

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0) {
			pointer.heardPress();
			if (press(event.x(), event.y())) return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (event.button() == 0) pointer.heardRelease();
		return super.mouseReleased(event);
	}

	/** A click the game didn't pass on: a button, or a text box to type in. */
	private void missedPress(double x, double y) {
		if (press(x, y)) return;
		for (GuiEventListener child : children()) {
			if (child instanceof EditBox box && box.isMouseOver(x, y)) {
				setFocused(box);
				return;
			}
		}
	}

	protected boolean press(double x, double y) {
		for (Hit h : List.copyOf(hits)) {
			if (h.contains(x, y)) {
				Mc.click();
				h.action().run();
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void onClose() {
		Mc.setScreen(parent);
	}
}
