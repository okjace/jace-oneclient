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
 * A Server Discovery window in Poly+'s look. It is drawn over what it was opened from, so the
 * OneClient lobby stays in view behind it: Server Discovery itself sits in the lobby's Servers page,
 * and its dialogs (Add your server, Report) float over that, dimmed. Buttons work even when
 * another mod takes the click first (see Pointer).
 */
abstract class Window extends Screen {
	protected record Hit(String label, int x, int y, int w, int h, Runnable action) {
		boolean contains(double mx, double my) {
			return Look.over(mx, my, x, y, w, h);
		}
	}

	protected static final int PAD = 14;
	protected static final int BUTTON_H = 18;

	/** Drawing the lobby behind a window threw once: from then on the game's own background is used. */
	private static boolean lobbyBroken;

	protected final Screen parent;
	private final Pointer pointer = new Pointer();
	protected final List<Hit> hits = new ArrayList<>();
	private final List<int[]> fields = new ArrayList<>();
	private final long opened = System.nanoTime();
	/** Being drawn as the backdrop of another window: draw only, take no clicks. */
	protected boolean asBackdrop;
	/** The panel, worked out by layout(), in this window's own units (see zoom). */
	protected int left, top, pw, ph;
	/** The screen's size in this window's own units. */
	protected int vw, vh;

	Window(String title, Screen parent) {
		super(Component.literal(title));
		this.parent = parent;
	}

	/** Sets left, top, pw and ph for vw and vh. */
	protected abstract void layout();

	/** How big this window's units are, in the game's menu units (1: the same). */
	protected float zoom() {
		return Lobby.zoom();
	}

	private void sizes() {
		float z = zoom();
		vw = Math.round(this.width / z);
		vh = Math.round(this.height / z);
	}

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
		fields.clear();
		sizes();
		layout();
	}

	/**
	 * Draws what this window was opened from behind it: another window, or the lobby itself.
	 * False when there was nothing to draw (or the lobby couldn't be drawn).
	 */
	protected boolean drawParent(GuiGraphicsExtractor g) {
		if (parent instanceof Window window) {
			window.drawAsBackdrop(g);
			return true;
		}
		if (parent == null || lobbyBroken) return false;
		try {
			drawScreen(parent, g);
			return true;
		} catch (Throwable t) {
			lobbyBroken = true;
			JaceDiscovery.LOG.warn("Couldn't draw the lobby behind Server Discovery, so the game's own background is used", t);
			return false;
		}
	}

	void drawAsBackdrop(GuiGraphicsExtractor g) {
		asBackdrop = true;
		try {
			drawScreen(this, g);
		} finally {
			asBackdrop = false;
		}
	}

	/** The panel this window is drawn on. Dialogs dim what's behind and float a glass panel. */
	protected void drawPanel(GuiGraphicsExtractor g, float in) {
		g.fill(0, 0, vw, vh, Look.fade(0x8C000000, in));
		Look.panel(g, left, top, pw, ph, in);
		Look.text(g, this.font, Look.clip(this.font, this.title.getString(), pw - PAD * 2, Look.TITLE), left + PAD, top + PAD,
			Look.fade(Look.TEXT, in), Look.TITLE);
	}

	/** Draws a whole screen (its background, then the rest), with the pointer nowhere on it on 26.3. */
	private static void drawScreen(Screen screen, GuiGraphicsExtractor g) {
		//#if MC >= 26.4
		screen.extractBackground(g);
		screen.extractRenderState(g);
		//#else
		screen.extractBackground(g, -1, -1, 0f);
		screen.extractRenderState(g, -1, -1, 0f);
		//#endif
	}

	//#if MC >= 26.4
	@Override
	public void extractBackground(GuiGraphicsExtractor graphics) {
		if (!drawParent(graphics)) super.extractBackground(graphics);
		background(graphics);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		// the text boxes sit in this window's units too
		float z = zoom();
		graphics.pose().pushMatrix();
		graphics.pose().scale(z, z);
		try {
			super.extractRenderState(graphics);
		} finally {
			graphics.pose().popMatrix();
		}
		foreground(graphics);
	}
	//#else
	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		if (!drawParent(graphics)) super.extractBackground(graphics, mouseX, mouseY, delta);
		background(graphics);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		// the text boxes sit in this window's units too
		float z = zoom();
		graphics.pose().pushMatrix();
		graphics.pose().scale(z, z);
		try {
			super.extractRenderState(graphics, mouseX, mouseY, delta);
		} finally {
			graphics.pose().popMatrix();
		}
		foreground(graphics);
	}
	//#endif

	private void background(GuiGraphicsExtractor graphics) {
		sizes();
		layout();
		float in = in();
		float z = zoom();
		graphics.pose().pushMatrix();
		graphics.pose().scale(z, z);
		try {
			drawPanel(graphics, in);
			for (int[] f : fields) {
				Look.glass(graphics, f[0], f[1], f[2], f[3], 6, Look.fade(0x70475266, in), Look.fade(Look.EDGE, in));
			}
			back(graphics, in);
		} finally {
			graphics.pose().popMatrix();
		}
	}

	private void foreground(GuiGraphicsExtractor graphics) {
		List<Hit> kept = asBackdrop ? List.copyOf(hits) : null;
		hits.clear();
		float z = zoom();
		double mx = asBackdrop ? -1 : Pointer.x() / z;
		double my = asBackdrop ? -1 : Pointer.y() / z;
		float in = in();
		graphics.pose().pushMatrix();
		graphics.pose().scale(z, z);
		try {
			String sub = subtitle();
			if (!sub.isEmpty()) {
				Look.text(graphics, this.font, Look.clip(this.font, sub, pw - PAD * 2, Look.BODY), left + PAD, top + PAD + 17,
					Look.fade(subtitleColor(), in), Look.BODY);
			}
			front(graphics, mx, my, in);
		} finally {
			graphics.pose().popMatrix();
		}
		if (asBackdrop) {
			hits.clear();
			hits.addAll(kept);
			return;
		}
		if (pointer.poll() == Pointer.MISSED_PRESS) missedPress(mx, my);
	}

	protected int subtitleColor() {
		return Look.DIM;
	}

	/** A pill button; off buttons do nothing. */
	protected void button(GuiGraphicsExtractor g, String label, int x, int y, int w, int kind, double mx, double my,
			float in, Runnable action) {
		Look.button(g, this.font, label, x, y, w, BUTTON_H, mx, my, kind, in);
		if (action != null && kind != Look.OFF_KIND && !asBackdrop) hits.add(new Hit(label, x, y, w, BUTTON_H, action));
	}

	/** A text box in Poly+'s look: a rounded glass field, the box itself without its own frame. */
	protected EditBox field(int x, int y, int w, int max, String hint, String value) {
		fields.add(new int[] {x, y, w, 20});
		EditBox box = new EditBox(this.font, x + 7, y + 6, w - 14, 10, Component.literal(hint));
		box.setBordered(false);
		box.setMaxLength(max);
		box.setHint(Component.literal(hint));
		box.setValue(value);
		addRenderableWidget(box);
		return box;
	}

	protected String clip(String text, int width) {
		return Look.clip(this.font, text, width, Look.BODY);
	}

	// ---- input ----

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0) {
			pointer.heardPress();
			float z = zoom();
			double x = event.x() / z;
			double y = event.y() / z;
			if (press(x, y)) return true;
			if (z == 1f) {
				if (super.mouseClicked(event, doubleClick)) return true;
			} else if (focusBox(x, y)) {
				return true;
			}
			return pressedNothing(x, y);
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (event.button() == 0) pointer.heardRelease();
		return super.mouseReleased(event);
	}

	/** A click the game didn't pass on (x and y in this window's units): a button, or a text box to type in. */
	private void missedPress(double x, double y) {
		if (press(x, y)) return;
		if (focusBox(x, y)) return;
		pressedNothing(x, y);
	}

	/** Puts the cursor in the text box at x, y (in this window's units), if there is one there. */
	private boolean focusBox(double x, double y) {
		for (GuiEventListener child : children()) {
			if (child instanceof EditBox box && box.isMouseOver(x, y)) {
				setFocused(box);
				return true;
			}
		}
		return false;
	}

	/** A click on no button (x and y in this window's units). */
	protected boolean pressedNothing(double x, double y) {
		return false;
	}

	/** Presses the button at x, y (in this window's units). */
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
