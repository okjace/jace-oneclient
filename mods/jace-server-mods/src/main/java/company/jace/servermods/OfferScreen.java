package company.jace.servermods;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * What the server offers, in OneClient's look: its resource pack (when it sent one) and each mod
 * with its name, what the server says it does and its size, under a red warning. Nothing happens
 * until the player presses a button. Reads Session every frame, so downloads show as they go.
 */
final class OfferScreen extends Screen {
	static final String WARNING = "Only install mods from people you know and trust. A mod can do anything on your computer.";
	private static final int PAD = 12;
	private static final int GAP = 6;

	private record Hit(int x, int y, int w, int h, Runnable action) {
		boolean contains(double mx, double my) {
			return Look.over(mx, my, x, y, w, h);
		}
	}

	private final Screen parent;
	private final Pointer pointer = new Pointer();
	private final List<Hit> hits = new ArrayList<>();
	private final long opened = System.nanoTime();
	private double scroll;
	private int maxScroll;
	private int listTop;
	private int listBottom;

	OfferScreen(Screen parent) {
		super(Component.literal("Mods from the server"));
		this.parent = parent instanceof OfferScreen || parent instanceof RestartScreen ? null : parent;
	}

	Screen parent() {
		return parent;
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

		List<Session.ModState> mods = Session.mods();
		List<Session.PackAsk> packs = Session.packs();
		int pw = Math.min(440, this.width - 24);
		int ph = this.height - 24;
		int left = this.width / 2 - pw / 2;
		int inner = pw - PAD * 2;

		// how tall the content is, to size the window to it
		int warningH = mods.isEmpty() ? 0 : Look.wrappedHeight(this.font, WARNING, inner - 16) + 12 + GAP;
		int contentH = 0;
		if (!packs.isEmpty()) contentH += packHeight(packs, inner) + GAP;
		for (Session.ModState m : mods) contentH += modHeight(m, inner) + GAP;
		int header = 38;
		int footer = 34;
		ph = Math.min(ph, header + warningH + contentH + footer);
		int top = this.height / 2 - ph / 2 + Math.round((1 - in) * 8);
		Look.panel(g, left, top, pw, ph, in);

		String title = mods.isEmpty() ? Session.serverName() + " has a resource pack" : Session.serverName() + " offers mods";
		g.text(this.font, clip(title, inner), left + PAD, top + PAD, Look.fade(Look.TEXT, in), false);
		String sub = "Nothing is installed until you press Install.";
		if (mods.isEmpty()) sub = "Choose whether to use it.";
		g.text(this.font, clip(sub, inner), left + PAD, top + PAD + 12, Look.fade(Look.DIM, in), false);

		int y = top + header;
		if (!mods.isEmpty()) {
			int wh = warningH - GAP;
			Look.round(g, left + PAD, y, inner, wh, 5, Look.fade(Look.RED_DARK, in));
			g.fill(left + PAD, y + 3, left + PAD + 2, y + wh - 3, Look.fade(Look.RED, in));
			Look.wrapped(g, this.font, WARNING, left + PAD + 10, y + 6, inner - 16, Look.fade(Look.RED, in));
			y += warningH;
		}

		listTop = y;
		listBottom = top + ph - footer;
		maxScroll = Math.max(0, contentH - (listBottom - listTop));
		scroll = Math.max(0, Math.min(maxScroll, scroll));
		g.enableScissor(left + 1, listTop, left + pw - 1, listBottom);
		int cy = listTop - (int) Math.round(scroll);
		if (!packs.isEmpty()) {
			int h = packHeight(packs, inner);
			drawPack(g, packs, left + PAD, cy, inner, h, mx, my, in);
			cy += h + GAP;
		}
		for (Session.ModState m : mods) {
			int h = modHeight(m, inner);
			if (cy + h > listTop && cy < listBottom) drawMod(g, m, left + PAD, cy, inner, h, mx, my, in);
			cy += h + GAP;
		}
		g.disableScissor();
		if (maxScroll > 0) {
			int trackH = listBottom - listTop;
			int barH = Math.max(16, trackH * trackH / (trackH + maxScroll));
			int barY = listTop + (int) ((trackH - barH) * (scroll / maxScroll));
			Look.round(g, left + pw - 6, barY, 3, barH, 1, Look.fade(Look.HOVERED, in));
		}

		// Done: the pack has to be answered first
		boolean canClose = packs.isEmpty();
		int bw = 80;
		Look.button(g, this.font, "Done", left + pw - PAD - bw, top + ph - 26, bw, 18, mx, my,
				canClose ? Look.PLAIN_KIND : Look.OFF_KIND, in);
		if (canClose) hits.add(new Hit(left + pw - PAD - bw, top + ph - 26, bw, 18, this::onClose));
		String foot = Install.hasHotwire() ? "Installs go in through Hotwire." : "Without Hotwire, mods go in when the game starts again.";
		if (!canClose) foot = "Answer about the resource pack to carry on.";
		g.text(this.font, clip(foot, pw - PAD * 3 - bw), left + PAD, top + ph - 21, Look.fade(Look.DIM, in), false);
	}

	// ---- the resource pack ----

	private String packText(List<Session.PackAsk> packs) {
		Offer offer = Session.offer();
		if (offer != null && offer.pack() != null && !offer.pack().description().isBlank()) return offer.pack().description();
		for (Session.PackAsk p : packs) {
			if (p.prompt() != null && !p.prompt().getString().isBlank()) {
				return p.prompt().getString().replaceAll("§.", "");
			}
		}
		return "The server didn't say what it changes.";
	}

	private boolean required(List<Session.PackAsk> packs) {
		return packs.stream().anyMatch(Session.PackAsk::required);
	}

	private int packHeight(List<Session.PackAsk> packs, int w) {
		int h = 10 + 10 + 4 + Look.wrappedHeight(this.font, packText(packs), w - 20);
		if (required(packs)) h += 4 + Look.wrappedHeight(this.font, requiredLine(), w - 20);
		return h + 8 + 18 + 10;
	}

	private static String requiredLine() {
		return "The server needs it: saying no takes you off the server.";
	}

	private void drawPack(GuiGraphicsExtractor g, List<Session.PackAsk> packs, int x, int y, int w, int h,
			double mx, double my, float in) {
		Look.round(g, x, y, w, h, 5, Look.fade(Look.CARD, in));
		int tx = x + 10;
		g.text(this.font, "Resource pack", tx, y + 10, Look.fade(Look.TEXT, in), false);
		String from = hostOf(packs.get(0).url().toString());
		if (!from.isEmpty()) {
			String f = "From " + from;
			g.text(this.font, f, x + w - 10 - this.font.width(f), y + 10, Look.fade(Look.DIM, in), false);
		}
		int ty = y + 24;
		ty += Look.wrapped(g, this.font, packText(packs), tx, ty, w - 20, Look.fade(Look.MUTED, in));
		if (required(packs)) {
			ty += 4;
			ty += Look.wrapped(g, this.font, requiredLine(), tx, ty, w - 20, Look.fade(0xFFFFD27A, in));
		}
		int by = y + h - 28;
		boolean required = required(packs);
		button(g, "Use it", tx, by, 90, Look.ACCENT_KIND, mx, my, in, () -> answerPack(true));
		button(g, required ? "Leave server" : "Don't use it", tx + 96, by, 90, Look.PLAIN_KIND, mx, my, in,
				() -> answerPack(false));
	}

	private void answerPack(boolean yes) {
		boolean leaving = !yes && required(Session.packs());
		// with nothing else to ask, the screen goes once the pack is answered
		if (Session.mods().isEmpty() && !leaving) Mc.setScreen(parent);
		Session.answerPacks(yes);
	}

	// ---- one mod ----

	private int modHeight(Session.ModState m, int w) {
		String description = description(m);
		int h = 10 + 10 + 2 + 10 + 4 + Look.wrappedHeight(this.font, description, w - 20);
		String note = stateLine(m);
		if (!note.isEmpty()) h += 4 + Look.wrappedHeight(this.font, note, w - 20);
		if (m.state == Session.State.DOWNLOADING) h += 8;
		if (hasButtons(m)) h += 8 + 18;
		return h + 10;
	}

	private static String description(Session.ModState m) {
		return m.mod.description().isBlank() ? "The server didn't say what this mod does." : m.mod.description();
	}

	private static boolean hasButtons(Session.ModState m) {
		return switch (m.state) {
			case ASK, SKIPPED, HOTWIRE_PROMPT, FAILED -> true;
			default -> false;
		};
	}

	private static String stateLine(Session.ModState m) {
		return switch (m.state) {
			case ASK -> "";
			case DOWNLOADING -> m.total > 0
					? "Downloading " + Look.size(m.received) + " of " + Look.size(m.total)
					: "Downloading " + Look.size(m.received);
			case INSTALLING -> m.note;
			case INSTALLED -> "Installed and running.";
			case ALREADY -> "Already in your game.";
			case RESTART -> "Installed. Restart the game to finish installing it.";
			case REJOIN -> "Installed. Leave the server and join again to use it.";
			case SKIPPED -> "Not installed: you said no.";
			case HOTWIRE_PROMPT -> m.note.isBlank() ? "Hotwire is asking first. Accept it, then press Install again." : m.note;
			case FAILED -> "Not installed. " + m.note;
		};
	}

	private int stateColor(Session.ModState m) {
		return switch (m.state) {
			case INSTALLED, ALREADY -> Look.GREEN;
			case RESTART, REJOIN, HOTWIRE_PROMPT -> 0xFFFFD27A;
			case FAILED -> Look.RED;
			default -> Look.MUTED;
		};
	}

	private void drawMod(GuiGraphicsExtractor g, Session.ModState m, int x, int y, int w, int h,
			double mx, double my, float in) {
		Look.round(g, x, y, w, h, 5, Look.fade(Look.CARD, in));
		int tx = x + 10;
		String size = Look.size(m.mod.size() >= 0 ? m.mod.size() : m.total);
		int sizeW = this.font.width(size);
		String name = m.mod.name();
		g.text(this.font, clip(name, w - 30 - sizeW - 60), tx, y + 10, Look.fade(Look.TEXT, in), false);
		if (!m.mod.version().isBlank()) {
			int nx = tx + this.font.width(clip(name, w - 30 - sizeW - 60)) + 6;
			g.text(this.font, clip(m.mod.version(), Math.max(0, x + w - 16 - sizeW - nx)), nx, y + 10, Look.fade(Look.DIM, in), false);
		}
		g.text(this.font, size, x + w - 10 - sizeW, y + 10, Look.fade(Look.MUTED, in), false);
		String from = m.mod.fromServer() ? "Sent by this server" : "Downloaded from " + hostOf(m.mod.url());
		g.text(this.font, clip(from + "  ·  " + m.mod.file(), w - 20), tx, y + 22, Look.fade(Look.DIM, in), false);
		int ty = y + 36;
		ty += Look.wrapped(g, this.font, description(m), tx, ty, w - 20,
				Look.fade(m.mod.description().isBlank() ? Look.DIM : Look.MUTED, in));
		String note = stateLine(m);
		if (!note.isEmpty()) {
			ty += 4;
			ty += Look.wrapped(g, this.font, note, tx, ty, w - 20, Look.fade(stateColor(m), in));
		}
		if (m.state == Session.State.DOWNLOADING) {
			int barW = w - 20;
			Look.round(g, tx, ty + 3, barW, 4, 2, Look.fade(Look.HOVERED, in));
			if (m.total > 0) {
				int fill = (int) Math.min(barW, barW * m.received / Math.max(1, m.total));
				if (fill > 2) Look.round(g, tx, ty + 3, fill, 4, 2, Look.fade(Look.ACCENT, in));
			}
		}
		if (hasButtons(m)) {
			int by = y + h - 28;
			switch (m.state) {
				case ASK -> {
					button(g, "Install", tx, by, 90, Look.ACCENT_KIND, mx, my, in, () -> Session.choose(m, true));
					button(g, "Don't install", tx + 96, by, 90, Look.PLAIN_KIND, mx, my, in, () -> Session.choose(m, false));
				}
				case SKIPPED -> button(g, "Install", tx, by, 90, Look.PLAIN_KIND, mx, my, in, () -> Session.choose(m, true));
				case HOTWIRE_PROMPT -> button(g, "Install", tx, by, 90, Look.ACCENT_KIND, mx, my, in, () -> Session.choose(m, true));
				case FAILED -> {
					button(g, "Try again", tx, by, 90, Look.PLAIN_KIND, mx, my, in, () -> Session.choose(m, true));
					button(g, "Don't install", tx + 96, by, 90, Look.PLAIN_KIND, mx, my, in, () -> Session.choose(m, false));
				}
				default -> {}
			}
		}
	}

	private void button(GuiGraphicsExtractor g, String label, int x, int y, int w, int kind, double mx, double my,
			float in, Runnable action) {
		Look.button(g, this.font, label, x, y, w, 18, mx, my, kind, in);
		// only the part inside the list can be pressed
		int top = Math.max(y, listTop);
		int bottom = Math.min(y + 18, listBottom);
		if (bottom > top) hits.add(new Hit(x, top, w, bottom - top, action));
	}

	private static String hostOf(String url) {
		try {
			String host = URI.create(url).getHost();
			return host == null ? "" : host;
		} catch (IllegalArgumentException e) {
			return "";
		}
	}

	private String clip(String text, int width) {
		if (width <= 0) return "";
		if (this.font.width(text) <= width) return text;
		return this.font.plainSubstrByWidth(text, Math.max(0, width - this.font.width("…"))) + "…";
	}

	// ---- input ----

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

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		scroll = Math.max(0, Math.min(maxScroll, scroll - vertical * 24));
		return true;
	}

	private boolean press(double x, double y) {
		for (Hit h : List.copyOf(hits)) {
			if (h.contains(x, y)) {
				Mc.click();
				h.action().run();
				return true;
			}
		}
		return false;
	}

	/** Escape closes only when nothing must be answered (a pack can't be left unanswered). */
	@Override
	public boolean shouldCloseOnEsc() {
		return Session.packs().isEmpty();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void onClose() {
		if (!Session.packs().isEmpty()) return;
		Mc.setScreen(parent);
		Session.dismissed();
	}
}
