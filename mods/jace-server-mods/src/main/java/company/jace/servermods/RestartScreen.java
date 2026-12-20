package company.jace.servermods;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** "Restart the game to finish installing <name>": Restart now or Later. */
final class RestartScreen extends Screen {
	private record Hit(int x, int y, int w, int h, Runnable action) {}

	private final Screen parent;
	private final Pointer pointer = new Pointer();
	private final List<Hit> hits = new ArrayList<>();
	private final long opened = System.nanoTime();

	RestartScreen(Screen parent) {
		super(Component.literal("Restart the game"));
		this.parent = parent instanceof OfferScreen || parent instanceof RestartScreen ? null : parent;
	}

	static String names(List<String> names) {
		if (names.isEmpty()) return "the mods";
		if (names.size() == 1) return names.get(0);
		if (names.size() == 2) return names.get(0) + " and " + names.get(1);
		return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
	}

	//#if MC >= 26.4
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		draw(graphics);
		if (pointer.poll() == Pointer.MISSED_PRESS) press(Pointer.x(), Pointer.y());
	}
	//#else
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		draw(graphics);
		if (pointer.poll() == Pointer.MISSED_PRESS) press(Pointer.x(), Pointer.y());
	}
	//#endif

	private void draw(GuiGraphicsExtractor g) {
		hits.clear();
		double mx = Pointer.x();
		double my = Pointer.y();
		float in = Math.min(1, (System.nanoTime() - opened) / 180_000_000f);
		in = 1 - (1 - in) * (1 - in);
		int pw = Math.min(340, this.width - 24);
		int inner = pw - 24;
		String title = "Restart the game to finish installing " + names(Session.restartFor()) + ".";
		String body = Restart.canRestart()
				? "Restart now closes the game and starts it again. Leaving the server first is fine."
				: "Restart now closes the game. Start it again from Jace OneClient.";
		int th = Look.wrappedHeight(this.font, title, inner);
		int bh = Look.wrappedHeight(this.font, body, inner);
		int ph = 12 + th + 6 + bh + 14 + 20 + 12;
		int left = this.width / 2 - pw / 2;
		int top = this.height / 2 - ph / 2 + Math.round((1 - in) * 8);
		Look.panel(g, left, top, pw, ph, in);
		int y = top + 12;
		y += Look.wrapped(g, this.font, title, left + 12, y, inner, Look.fade(Look.TEXT, in));
		y += 6;
		Look.wrapped(g, this.font, body, left + 12, y, inner, Look.fade(Look.MUTED, in));
		int by = top + ph - 32;
		int bw = 100;
		Look.button(g, this.font, "Later", left + pw - 12 - bw, by, bw, 20, mx, my, Look.PLAIN_KIND, in);
		hits.add(new Hit(left + pw - 12 - bw, by, bw, 20, this::onClose));
		Look.button(g, this.font, "Restart now", left + pw - 18 - bw * 2, by, bw, 20, mx, my, Look.ACCENT_KIND, in);
		hits.add(new Hit(left + pw - 18 - bw * 2, by, bw, 20, Restart::now));
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0) pointer.heardPress();
		if (event.button() == 0 && press(event.x(), event.y())) return true;
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (event.button() == 0) pointer.heardRelease();
		return super.mouseReleased(event);
	}

	private boolean press(double x, double y) {
		for (Hit h : List.copyOf(hits)) {
			if (Look.over(x, y, h.x(), h.y(), h.w(), h.h())) {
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

	/** Later: back to the game. The mods go in the next time it starts. */
	@Override
	public void onClose() {
		Mc.setScreen(parent);
		if (!Session.restartFor().isEmpty()) {
			Mc.toast("Restart later", names(Session.restartFor()) + " goes in when the game starts again.");
		}
	}
}
