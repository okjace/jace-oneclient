package company.jace.record;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** A small Jace Record window in OneClient's look: a navy rounded panel with a title and flat buttons. */
abstract class JaceScreen extends Screen {
	private record Hit(int x1, int y1, int x2, int y2, Runnable action) {}

	protected final Screen parent;
	private final List<Hit> hits = new ArrayList<>();
	private final long opened = System.nanoTime();
	private final Pointer pointer = new Pointer();

	JaceScreen(String title, Screen parent) {
		super(Component.literal(title));
		this.parent = parent;
	}

	protected abstract int panelWidth();

	protected abstract int panelHeight();

	/** Draws what's inside the panel, below its title (buttons with button()). */
	protected abstract void content(GuiGraphicsExtractor g, double mx, double my, float alpha);

	protected int left() {
		return this.width / 2 - panelWidth() / 2;
	}

	protected int top() {
		return this.height / 2 - panelHeight() / 2;
	}

	protected float alpha() {
		float t = Math.min(1, (System.nanoTime() - opened) / 180_000_000f);
		return 1 - (1 - t) * (1 - t);
	}

	//#if MC >= 26.4
	@Override
	public void extractBackground(GuiGraphicsExtractor graphics) {
		super.extractBackground(graphics);
		panel(graphics);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		contents(graphics);
	}
	//#else
	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractBackground(graphics, mouseX, mouseY, delta);
		panel(graphics);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		contents(graphics);
	}
	//#endif

	/** Under the widgets (a text box sits on the panel). */
	private void panel(GuiGraphicsExtractor g) {
		float a = alpha();
		int l = left();
		int t = top();
		Ui.panel(g, l, t, l + panelWidth(), t + panelHeight(), a);
		g.text(this.font, this.title.getString(), l + 12, t + 12, Indicator.alpha(0xFFFFFFFF, a), false);
		g.fill(l + 8, t + 29, l + panelWidth() - 8, t + 30, Indicator.alpha(Ui.EDGE, a));
	}

	private void contents(GuiGraphicsExtractor g) {
		Minecraft mc = Minecraft.getInstance();
		double mx = mc.mouseHandler.getScaledXPos(mc.getWindow());
		double my = mc.mouseHandler.getScaledYPos(mc.getWindow());
		hits.clear();
		content(g, mx, my, alpha());
		switch (pointer.poll()) {
			case Pointer.MISSED_PRESS -> press(mx, my);
			case Pointer.MISSED_RELEASE -> release(mx, my);
			default -> {}
		}
	}

	/** A left click at x, y: runs the button there. */
	protected boolean press(double x, double y) {
		for (Hit h : List.copyOf(hits)) {
			if (x >= h.x1() && x < h.x2() && y >= h.y1() && y < h.y2()) {
				Mc.click();
				h.action().run();
				return true;
			}
		}
		return false;
	}

	/** The left button let go at x, y. */
	protected boolean release(double x, double y) {
		return false;
	}

	protected void button(GuiGraphicsExtractor g, String label, int x, int y, int w, double mx, double my,
			boolean accent, float alpha, Runnable action) {
		Ui.button(g, this.font, label, x, y, w, 20, mx, my, accent, alpha);
		hits.add(new Hit(x, y, x + w, y + 20, action));
	}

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
		if (event.button() == 0) {
			pointer.heardRelease();
			if (release(event.x(), event.y())) return true;
		}
		return super.mouseReleased(event);
	}

	@Override
	public void onClose() {
		Mc.setScreen(parent);
	}
}
