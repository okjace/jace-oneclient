package company.jace.record;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import com.mojang.blaze3d.Blaze3D;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Your recordings, newest first, in OneClient's dark look: a picture of each with how long it
 * runs, its size and date; click the picture to play it, or edit it in Jace Design, rename it or
 * delete it (to the Trash).
 */
final class RecordingsScreen extends Screen {
	private final Pointer pointer = new Pointer();
	private static final int EDGE = Ui.EDGE;
	private static final int CARD = Ui.CARD;
	private static final int CARD_HOVER = Ui.CARD_HOVER;
	private static final int THUMB_EMPTY = 0xFF141A36;
	private static final int GREY = Ui.GREY;
	private static final int DIM = Ui.DIM;

	private static final int ROW = 62;
	private static final int GAP = 6;
	private static final int THUMB_W = 96;
	private static final int THUMB_H = 54;
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a");

	private record Entry(Path file, String size, String date) {}

	/** Something on screen that can be clicked, made while drawing; list ones only where the list shows. */
	private record Hit(int x1, int y1, int x2, int y2, boolean list, Runnable action) {
		boolean contains(double x, double y) {
			return x >= x1 && x < x2 && y >= y1 && y < y2;
		}
	}

	private final Screen parent;
	private final List<Entry> files = new ArrayList<>();
	private final List<Hit> hits = new ArrayList<>();
	private boolean drawingList;
	private int shownTop;
	private int shownBottom;
	private long totalBytes;
	private float scroll;
	private float scrollTarget;
	private long opened = System.nanoTime();
	private long last;

	RecordingsScreen(Screen parent) {
		super(Component.literal("Recordings"));
		this.parent = parent;
		load();
	}

	/** Lists the folder again (after a rename or delete). */
	void reload() {
		load();
	}

	private void load() {
		files.clear();
		totalBytes = 0;
		Path recording = Recorder.current();
		List<Path> paths = new ArrayList<>();
		for (Path dir : Recorder.folders()) {
			if (!Files.isDirectory(dir)) continue;
			try (Stream<Path> list = Files.list(dir)) {
				list.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".mp4") && Files.isRegularFile(p))
						.filter(p -> !p.equals(recording)) // still being recorded
						.forEach(paths::add);
			} catch (IOException e) {
				Recorder.LOG.warn("Couldn't list recordings in {}", dir, e);
			}
		}
		paths.sort(Comparator.comparing(RecordingsScreen::modified).reversed());
		for (Path p : paths) {
			try {
				long bytes = Files.size(p);
				LocalDateTime when = LocalDateTime.ofInstant(Files.getLastModifiedTime(p).toInstant(), ZoneId.systemDefault());
				files.add(new Entry(p, size(bytes), when.format(WHEN)));
				totalBytes += bytes;
			} catch (IOException ignored) {
			}
		}
	}

	private static long modified(Path p) {
		try {
			return Files.getLastModifiedTime(p).toMillis();
		} catch (IOException e) {
			return 0;
		}
	}

	static String size(long bytes) {
		if (bytes >= 1L << 30) return String.format("%.1f GB", bytes / (double) (1L << 30));
		if (bytes >= 1L << 20) return String.format("%.1f MB", bytes / (double) (1L << 20));
		return Math.max(1, bytes / 1024) + " KB";
	}

	@Override
	protected void init() {
		opened = System.nanoTime();
		if (files.isEmpty() || Recorder.saving()) load();
	}

	// ---- layout

	private int panelWidth() {
		return Math.min(560, this.width - 24);
	}

	private int panelLeft() {
		return this.width / 2 - panelWidth() / 2;
	}

	private int listTop() {
		return 12 + 34;
	}

	private int listBottom() {
		return this.height - 12 - 34;
	}

	private float maxScroll() {
		int content = files.size() * (ROW + GAP) - GAP;
		return Math.max(0, content - (listBottom() - listTop()));
	}

	// ---- drawing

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
		long now = System.nanoTime();
		float dt = last == 0 ? 0 : Math.min(0.1f, (now - last) / 1e9f);
		last = now;
		scrollTarget = Math.max(0, Math.min(maxScroll(), scrollTarget));
		scroll += (scrollTarget - scroll) * Math.min(1, dt * 16);
		if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;

		Minecraft mc = Minecraft.getInstance();
		double mx = mc.mouseHandler.getScaledXPos(mc.getWindow());
		double my = mc.mouseHandler.getScaledYPos(mc.getWindow());
		hits.clear();

		// fade and lift in when opened
		float in = Math.min(1, (now - opened) / 180_000_000f);
		in = 1 - (1 - in) * (1 - in);
		int lift = Math.round((1 - in) * 8);

		int left = panelLeft();
		int pw = panelWidth();
		int top = 12 + lift;
		int bottom = this.height - 12 + lift;
		Ui.panel(g, left, top, left + pw, bottom, in);

		// heading
		g.text(this.font, "Recordings", left + 12, top + 12, Indicator.alpha(0xFFFFFFFF, in), false);
		if (!files.isEmpty()) {
			String count = files.size() + (files.size() == 1 ? " recording" : " recordings") + "  ·  " + size(totalBytes);
			g.text(this.font, count, left + 12 + this.font.width("Recordings") + 10, top + 12, Indicator.alpha(DIM, in), false);
		}
		String recordKey = JaceRecord.keyName(JaceRecord.recordKey).getString();
		String hint = Recorder.recording() ? recordKey + " stops recording" : recordKey + " records, here or in a world";
		if (pw > 380) g.text(this.font, hint, left + pw - 12 - this.font.width(hint), top + 12, Indicator.alpha(DIM, in), false);
		g.fill(left + 8, top + 29, left + pw - 8, top + 30, Indicator.alpha(EDGE, in));

		int lt = listTop() + lift;
		int lb = listBottom() + lift;
		shownTop = lt;
		shownBottom = lb;
		if (files.isEmpty()) {
			int cy = (lt + lb) / 2 - 16;
			int cx = this.width / 2;
			Indicator.roundRect(g, cx - 9, cy - 9, cx + 9, cy + 9, Indicator.alpha(EDGE, in));
			Indicator.roundRect(g, cx - 4, cy - 4, cx + 4, cy + 4, Indicator.alpha(Indicator.RED, in));
			g.centeredText(this.font, Recorder.saving() ? "Saving your recording…" : "No recordings yet", cx, cy + 18,
					Indicator.alpha(0xFFFFFFFF, in));
			g.centeredText(this.font, "Press " + recordKey + " to record: in a world, or right here in the menus.",
					cx, cy + 32, Indicator.alpha(GREY, in));
		} else {
			g.enableScissor(left + 1, lt, left + pw - 1, lb);
			drawingList = true;
			int y = lt - Math.round(scroll);
			double rowMouseY = my >= lt && my < lb ? my : -1000;
			for (Entry e : files) {
				if (y + ROW >= lt && y < lb) drawRow(g, e, left + 10, y, pw - 20, mx, rowMouseY, in);
				y += ROW + GAP;
			}
			drawingList = false;
			g.disableScissor();
			// a thin scroll bar when it doesn't all fit
			float max = maxScroll();
			if (max > 0) {
				int track = lb - lt;
				int bar = Math.max(16, Math.round(track * track / (float) (track + max)));
				int barY = lt + Math.round((track - bar) * (scroll / max));
				g.fill(left + pw - 5, barY, left + pw - 3, barY + bar, Indicator.alpha(EDGE, in));
			}
		}

		// bottom buttons
		int by = bottom - 28;
		button(g, "Open folder", left + 10, by, 90, mx, my, false, in, () -> {
			try {
				Files.createDirectories(Recorder.folder());
			} catch (IOException ignored) {
			}
			Blaze3D.openPath(Recorder.folder());
		});
		button(g, Recorder.recording() || Flashback.recording() ? "Stop recording" : "Record", left + 104, by, 96, mx, my, false, in, Recorder::toggle);
		String style = RecordSettings.style == 1 ? "Style: replay" : RecordSettings.style == 0 ? "Style: video" : "Recording style";
		int sw = this.font.width(style) + 16;
		button(g, style, left + 204, by, sw, mx, my, false, in, () -> Mc.setScreen(new StyleScreen(this, false)));
		if (Flashback.installed() && left + 208 + sw + 110 < left + pw - 94) {
			button(g, "Flashback replays", left + 208 + sw, by, 106, mx, my, false, in, () -> {
				if (!Flashback.openReplays(this)) Mc.toast("Couldn't open Flashback", "Open its replays from Flashback's own menu.");
			});
		}
		button(g, "Done", left + pw - 10 - 80, by, 80, mx, my, true, in, this::onClose);
	}

	private void drawRow(GuiGraphicsExtractor g, Entry e, int x, int y, int w, double mx, double my, float in) {
		boolean hover = mx >= x && mx < x + w && my >= y && my < y + ROW;
		Indicator.roundRect(g, x, y, x + w, y + ROW, Indicator.alpha(hover ? CARD_HOVER : CARD, in));

		// the picture: click it to play
		int tx = x + 4;
		int ty = y + (ROW - THUMB_H) / 2;
		Thumbnails.Thumb thumb = Thumbnails.get(e.file());
		g.fill(tx, ty, tx + THUMB_W, ty + THUMB_H, Indicator.alpha(THUMB_EMPTY, in));
		if (thumb != null && thumb.id() != null) {
			// keep its shape inside the box
			float scale = Math.min(THUMB_W / (float) thumb.width(), THUMB_H / (float) thumb.height());
			int dw = Math.round(thumb.width() * scale);
			int dh = Math.round(thumb.height() * scale);
			Thumbnails.draw(g, thumb, tx + (THUMB_W - dw) / 2, ty + (THUMB_H - dh) / 2, dw, dh);
		} else if (thumb == null) {
			String dots = ".".repeat(1 + (int) (System.nanoTime() / 300_000_000L % 3));
			g.centeredText(this.font, dots, tx + THUMB_W / 2, ty + THUMB_H / 2 - 4, Indicator.alpha(DIM, in));
		}
		boolean overThumb = mx >= tx && mx < tx + THUMB_W && my >= ty && my < ty + THUMB_H;
		if (overThumb) {
			g.fill(tx, ty, tx + THUMB_W, ty + THUMB_H, 0x50000000);
			drawPlay(g, tx + THUMB_W / 2, ty + THUMB_H / 2, Indicator.alpha(0xFFFFFFFF, in));
		}
		if (thumb != null && thumb.seconds() >= 0) {
			String len = Indicator.time(thumb.seconds());
			int lw = this.font.width(len) + 6;
			g.fill(tx + THUMB_W - lw - 2, ty + THUMB_H - 12, tx + THUMB_W - 2, ty + THUMB_H - 2, 0xC0000000);
			g.text(this.font, len, tx + THUMB_W - lw + 1, ty + THUMB_H - 11, 0xFFFFFFFF, false);
		}
		hits.add(new Hit(tx, ty, tx + THUMB_W, ty + THUMB_H, true, () -> Mc.setScreen(new VideoScreen(this, e.file(), false))));

		// the buttons, right to left
		int by = y + (ROW - 20) / 2;
		int bx = x + w - 6 - 52;
		button(g, "Delete", bx, by, 52, mx, my, false, in, () -> confirmDelete(e.file()));
		bx -= 4 + 56;
		button(g, "Rename", bx, by, 56, mx, my, false, in, () -> Mc.setScreen(new RenameRecordingScreen(this, e.file())));
		bx -= 4 + 44;
		button(g, "Edit", bx, by, 44, mx, my, true, in, () -> JaceDesignScreen.edit(this, e.file()));

		// the words
		int wx = tx + THUMB_W + 10;
		int room = bx - 8 - wx;
		String name = e.file().getFileName().toString();
		if (name.toLowerCase().endsWith(".mp4")) name = name.substring(0, name.length() - 4);
		if (this.font.width(name) > room) name = this.font.plainSubstrByWidth(name, Math.max(0, room - 8)) + "…";
		g.text(this.font, name, wx, y + 14, Indicator.alpha(0xFFFFFFFF, in), false);
		String details = (thumb != null && thumb.seconds() >= 0 ? Indicator.time(thumb.seconds()) + "  ·  " : "") + e.size();
		g.text(this.font, details, wx, y + 27, Indicator.alpha(GREY, in), false);
		if (this.font.width(e.date()) <= room) g.text(this.font, e.date(), wx, y + 39, Indicator.alpha(DIM, in), false);
	}

	/** A flat button in OneClient's look; accent ones are the main thing to do. */
	private void button(GuiGraphicsExtractor g, String label, int x, int y, int w, double mx, double my,
			boolean accent, float in, Runnable action) {
		int h = 20;
		Ui.button(g, this.font, label, x, y, w, h, mx, my, accent, in);
		hits.add(new Hit(x, y, x + w, y + h, drawingList, action));
	}

	private static void drawPlay(GuiGraphicsExtractor g, int cx, int cy, int color) {
		for (int i = 0; i < 10; i++) {
			int half = i < 5 ? i : 9 - i;
			g.fill(cx - 3 + i, cy - half - 1, cx - 2 + i, cy + half + 1, color);
		}
	}

	// ---- input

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
		boolean inList = y >= shownTop && y < shownBottom;
		for (Hit h : List.copyOf(hits)) {
			if (h.contains(x, y) && (!h.list() || inList)) {
				Mc.click();
				h.action().run();
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
		scrollTarget = Math.max(0, Math.min(maxScroll(), scrollTarget - (float) vertical * (ROW + GAP) * 0.75f));
		return true;
	}

	private void confirmDelete(Path file) {
		Mc.setScreen(new ConfirmDeleteScreen(this, file));
	}

	@Override
	public void onClose() {
		Mc.setScreen(parent);
	}
}
