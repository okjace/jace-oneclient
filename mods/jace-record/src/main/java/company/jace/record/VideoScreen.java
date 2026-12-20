package company.jace.record;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Watches a recording in the game, filling the screen like a video player: move the mouse and a
 * bar comes up at the bottom (the timeline, play/pause, time, sound, Trim, Edit, Close), and it
 * fades away again a couple of seconds after the mouse stops. Click the picture to play or pause.
 * Space plays and pauses, the arrow keys skip 5 seconds, Esc closes.
 *
 * Trim is a quick cutter right here: split at the playhead (S), cut parts out and keep them again
 * (Delete), undo (Ctrl+Z), then export the parts you kept as a new video beside the original.
 * Edit opens the recording in Jace Design for everything else.
 */
final class VideoScreen extends Screen {
	private static final int CUT = 0xFF4A2433;
	private static final int CUT_EDGE = 0xFF7A3346;
	private static final long SHOW_FOR = 2_500_000_000L;

	private record Hit(int x1, int y1, int x2, int y2, Runnable action) {
		boolean contains(double x, double y) {
			return x >= x1 && x < x2 && y >= y1 && y < y2;
		}
	}

	private final Screen parent;
	private final Path file;
	private final Pointer pointer = new Pointer();
	private final List<Hit> hits = new ArrayList<>();
	private volatile VideoPlayer.Info info;
	private volatile String problem;
	private VideoPlayer player;
	private VideoTexture texture;

	private boolean editing;
	/** Where the parts start and end: 0, any splits, the end. */
	private List<Double> bounds = new ArrayList<>();
	/** Whether each part is kept. */
	private List<Boolean> keep = new ArrayList<>();
	private final Deque<Object[]> undo = new ArrayDeque<>();
	private Exporter exporter;
	private String exported;
	private Path exportedFile;

	// the bar: shown when the mouse moves, faded out after a while
	private long movedAt = System.nanoTime();
	private double lastMx = Double.NaN;
	private double lastMy = Double.NaN;
	private float shown = 1;
	private long lastFrame;
	private int barTop;

	private boolean scrubbing;
	private double scrubAt = -1;
	private long lastScrubSeek;
	// the timeline, as last drawn
	private int lineX;
	private int lineY;
	private int lineW;
	private int lineH;

	VideoScreen(Screen parent, Path file, boolean trim) {
		super(Component.literal(file.getFileName().toString().replaceFirst("(?i)\\.mp4$", "")));
		this.parent = parent;
		this.file = file;
		this.editing = trim;
		String ffmpeg = Ffmpeg.find();
		if (ffmpeg == null) {
			problem = "Watching needs ffmpeg. Install it, then try again.";
			return;
		}
		Thread t = new Thread(() -> {
			VideoPlayer.Info i = VideoPlayer.probe(ffmpeg, file);
			Minecraft.getInstance().execute(() -> {
				if (i == null) {
					problem = "This video can't be read.";
					return;
				}
				info = i;
				bounds = new ArrayList<>(List.of(0.0, i.seconds()));
				keep = new ArrayList<>(List.of(true));
				player = new VideoPlayer(ffmpeg, file, i);
				texture = new VideoTexture(player.width, player.height);
				player.seek(0);
				if (!trim) player.play();
			});
		}, "Jace Record: open video");
		t.setDaemon(true);
		t.start();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	// ---- the edit: parts

	private int partAt(double t) {
		for (int i = 0; i < keep.size(); i++) {
			if (t < bounds.get(i + 1) || i == keep.size() - 1) return i;
		}
		return 0;
	}

	private void remember() {
		undo.push(new Object[] {new ArrayList<>(bounds), new ArrayList<>(keep)});
		while (undo.size() > 50) undo.removeLast();
	}

	@SuppressWarnings("unchecked")
	private void undo() {
		Object[] last = undo.poll();
		if (last == null) return;
		bounds = (List<Double>) last[0];
		keep = (List<Boolean>) last[1];
	}

	private void split() {
		if (player == null) return;
		double t = player.position();
		int i = partAt(t);
		// not right on top of an edge
		if (t - bounds.get(i) < 0.1 || bounds.get(i + 1) - t < 0.1) return;
		remember();
		bounds.add(i + 1, t);
		keep.add(i + 1, keep.get(i));
	}

	private void toggleCut() {
		if (player == null) return;
		int i = partAt(player.position());
		remember();
		keep.set(i, !keep.get(i));
	}

	private List<Exporter.Part> keptParts() {
		List<Exporter.Part> parts = new ArrayList<>();
		for (int i = 0; i < keep.size(); i++) {
			if (!keep.get(i)) continue;
			double from = bounds.get(i);
			double to = bounds.get(i + 1);
			// next to another kept part: one part
			if (!parts.isEmpty() && Math.abs(parts.get(parts.size() - 1).to() - from) < 1e-6) {
				from = parts.remove(parts.size() - 1).from();
			}
			parts.add(new Exporter.Part(from, to));
		}
		return parts;
	}

	private double keptSeconds() {
		double s = 0;
		for (Exporter.Part p : keptParts()) s += p.to() - p.from();
		return s;
	}

	private boolean changed() {
		return keep.contains(false);
	}

	private void export() {
		if (info == null || exporter != null) return;
		if (!changed()) {
			exported = "Cut a part out first: the whole video is still there.";
			return;
		}
		if (keptParts().isEmpty()) {
			exported = "Every part is cut out: keep at least one.";
			return;
		}
		if (player != null) player.pause();
		exported = null;
		Exporter e = new Exporter(file, keptParts(), info.sound());
		exporter = e;
		e.start(() -> Minecraft.getInstance().execute(() -> exportDone(e)));
	}

	private void exportDone(Exporter e) {
		if (exporter != e) return;
		exporter = null;
		if (e.result() == null) {
			exported = "Not saved: " + e.problem();
			return;
		}
		exportedFile = e.result();
		exported = "Saved as " + e.result().getFileName();
		Path made = e.result();
		OneConfigPage.notify("Edited video saved", made.getFileName().toString(), false,
				new String[] {"Watch", "Recordings"},
				new Runnable[] {() -> Mc.setScreen(new VideoScreen(new RecordingsScreen(Mc.screen()), made, false)),
						() -> Mc.setScreen(new RecordingsScreen(Mc.screen()))});
	}

	// ---- drawing

	//#if MC >= 26.4
	@Override
	public void extractBackground(GuiGraphicsExtractor graphics) {
		graphics.fill(0, 0, this.width, this.height, 0xFF000000);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		draw(graphics);
	}
	//#else
	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		graphics.fill(0, 0, this.width, this.height, 0xFF000000);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		draw(graphics);
	}
	//#endif

	/** The bar stays up while paused, trimming, exporting, scrubbing or with the mouse on it. */
	private boolean barWanted(long now, double my) {
		if (player == null || !player.playing() || editing || exporter != null || scrubbing) return true;
		if (my >= barTop - 6) return true;
		return now - movedAt < SHOW_FOR;
	}

	private void draw(GuiGraphicsExtractor g) {
		long now = System.nanoTime();
		float dt = lastFrame == 0 ? 0 : Math.min(0.1f, (now - lastFrame) / 1e9f);
		lastFrame = now;
		double mx = Pointer.x();
		double my = Pointer.y();
		if (mx != lastMx || my != lastMy) {
			if (!Double.isNaN(lastMx)) movedAt = now;
			lastMx = mx;
			lastMy = my;
		}
		hits.clear();
		int w = this.width;
		int h = this.height;

		// keep to the kept parts while trimming
		if (player != null && editing && player.playing()) {
			double p = player.position();
			int i = partAt(p);
			if (!keep.get(i)) {
				int next = -1;
				for (int j = i + 1; j < keep.size(); j++) if (keep.get(j)) { next = j; break; }
				if (next < 0) player.pause();
				else player.seek(bounds.get(next));
			}
		}

		// the picture, as big as fits
		if (texture != null && player != null) {
			byte[] f = player.takeFrame();
			if (f != null) texture.upload(f);
			float scale = Math.min(w / (float) player.width, h / (float) player.height);
			int dw = Math.round(player.width * scale);
			int dh = Math.round(player.height * scale);
			texture.draw(g, (w - dw) / 2, (h - dh) / 2, dw, dh);
		} else {
			String text = problem != null ? problem : "Opening…";
			g.centeredText(this.font, text, w / 2, h / 2 - 4, problem != null ? 0xFFFF7070 : Ui.GREY);
		}

		// fade the bar in and out
		int rows = editing ? 2 : 1;
		barTop = h - 22 - rows * 24 - 6;
		float target = barWanted(now, my) ? 1 : 0;
		shown += (target - shown) * Math.min(1, dt * (target > shown ? 14 : 5));
		if (Math.abs(target - shown) < 0.01f) shown = target;
		if (shown > 0.01f) bar(g, w, h, mx, my, shown);

		if (scrubbing) {
			scrubAt = timeAt(mx);
			// a new picture at most a few times a second while dragging
			if (System.nanoTime() - lastScrubSeek > 120_000_000L) {
				lastScrubSeek = System.nanoTime();
				player.seek(scrubAt);
			}
		}
		switch (pointer.poll()) {
			case Pointer.MISSED_PRESS -> press(mx, my);
			case Pointer.MISSED_RELEASE -> release();
			default -> {}
		}
	}

	private void bar(GuiGraphicsExtractor g, int w, int h, double mx, double my, float a) {
		// a shade behind it, and the name at the top
		g.fillGradient(0, barTop - 30, w, h, Indicator.alpha(0x00000000, a), Indicator.alpha(0xD0000000, a));
		g.fillGradient(0, 0, w, 34, Indicator.alpha(0xA0000000, a), Indicator.alpha(0x00000000, a));
		g.text(this.font, this.title.getString(), 12, 10, Indicator.alpha(0xFFFFFFFF, a), true);
		if (editing) g.text(this.font, "Trimming", 12 + this.font.width(this.title.getString()) + 10, 10, Indicator.alpha(Ui.ACCENT, a), true);
		button(g, "Close", w - 12 - 56, 6, 56, mx, my, false, a, this::onClose);
		if (info == null || player == null) return;

		// the timeline across the bottom
		double pos = scrubAt >= 0 ? scrubAt : player.position();
		lineX = 12;
		lineW = w - 24;
		lineH = editing ? 12 : 4;
		lineY = barTop + 4;
		drawTimeline(g, pos, mx, my, a);

		// the trim row
		int by = lineY + lineH + 8;
		if (editing) {
			trimRow(g, w, by, pos, mx, my, a);
			by += 24;
		}

		// play, time | sound, Trim, Edit
		VideoPlayer pl = player;
		button(g, "", 12, by, 20, mx, my, true, a, pl::toggle);
		drawPlayIcon(g, 22, by + 10, player.playing(), Indicator.alpha(Ui.ON_ACCENT, a));
		String time = Indicator.time((long) pos) + " / " + Indicator.time(Math.round(info.seconds()));
		g.text(this.font, time, 40, by + 6, Indicator.alpha(0xFFFFFFFF, a), true);
		int x = w - 12;
		x -= 52;
		button(g, "Edit", x, by, 52, mx, my, true, a, () -> {
			pl.pause();
			JaceDesignScreen.edit(this, file);
		});
		if (!editing) {
			x -= 4 + 52;
			button(g, "Trim", x, by, 52, mx, my, false, a, () -> {
				editing = true;
				pl.pause();
			});
		}
		String sound = !info.sound() ? "No sound" : VideoPlayer.volume > 0 ? "Sound" : "Muted";
		x -= 4 + 60;
		button(g, sound, x, by, 60, mx, my, false, a, () -> {
			if (!info.sound()) return;
			VideoPlayer.volume = VideoPlayer.volume > 0 ? 0 : 1;
			if (pl.playing()) pl.seek(pl.position());
		});
	}

	private void trimRow(GuiGraphicsExtractor g, int w, int by, double pos, double mx, double my, float a) {
		if (exporter != null) {
			int pw = Math.min(260, w - 24 - 90);
			Indicator.roundRect(g, 12, by + 7, 12 + pw, by + 13, Indicator.alpha(Ui.EDGE, a));
			int done = Math.round(pw * exporter.progress());
			if (done > 3) Indicator.roundRect(g, 12, by + 7, 12 + done, by + 13, Indicator.alpha(Ui.ACCENT, a));
			g.text(this.font, "Exporting " + Math.round(exporter.progress() * 100) + "%", 12 + pw + 8, by + 6,
					Indicator.alpha(0xFFFFFFFF, a), true);
			Exporter e = exporter;
			button(g, "Cancel", w - 12 - 70, by, 70, mx, my, false, a, e::cancel);
			return;
		}
		int x = 12;
		button(g, "Split (S)", x, by, 64, mx, my, false, a, this::split);
		x += 68;
		boolean cut = !keep.get(partAt(pos));
		String cutLabel = cut ? "Keep part" : "Cut part (Del)";
		int cw = this.font.width(cutLabel) + 16;
		button(g, cutLabel, x, by, cw, mx, my, false, a, this::toggleCut);
		x += cw + 4;
		if (!undo.isEmpty()) {
			button(g, "Undo", x, by, 48, mx, my, false, a, this::undo);
			x += 52;
		}
		String status = exported != null ? exported
				: "Keeping " + Indicator.time(Math.round(keptSeconds())) + " of " + Indicator.time(Math.round(info.seconds()));
		int room = w - 12 - 70 - 4 - 60 - 8 - (x + 4);
		if (this.font.width(status) > room) status = this.font.plainSubstrByWidth(status, Math.max(0, room - 8)) + "…";
		g.text(this.font, status, x + 4, by + 6, Indicator.alpha(exported != null && exportedFile == null ? 0xFFFFD27A : 0xFFFFFFFF, a), true);
		button(g, "Done", w - 12 - 70 - 4 - 60, by, 60, mx, my, false, a, () -> editing = false);
		button(g, "Export", w - 12 - 70, by, 70, mx, my, true, a, this::export);
	}

	private void button(GuiGraphicsExtractor g, String label, int x, int y, int w, double mx, double my,
			boolean accent, float a, Runnable action) {
		Ui.button(g, this.font, label, x, y, w, 20, mx, my, accent, a);
		// only while the bar can be seen
		if (a > 0.3f) hits.add(new Hit(x, y, x + w, y + 20, action));
	}

	private void drawTimeline(GuiGraphicsExtractor g, double pos, double mx, double my, float a) {
		double total = Math.max(0.001, info.seconds());
		if (!editing) {
			Indicator.roundRect(g, lineX, lineY, lineX + lineW, lineY + lineH, Indicator.alpha(0x80FFFFFF, a));
			int played = (int) Math.round(lineW * pos / total);
			if (played > 3) Indicator.roundRect(g, lineX, lineY, lineX + played, lineY + lineH, Indicator.alpha(Ui.ACCENT, a));
		} else {
			int current = partAt(pos);
			for (int i = 0; i < keep.size(); i++) {
				int x1 = lineX + (int) Math.round(lineW * bounds.get(i) / total);
				int x2 = lineX + (int) Math.round(lineW * bounds.get(i + 1) / total);
				boolean kept = keep.get(i);
				g.fill(x1, lineY, x2, lineY + lineH, Indicator.alpha(kept ? (i == current ? Ui.BUTTON_HOVER : Ui.BUTTON) : CUT, a));
				if (!kept) {
					// stripes on a part that's cut out
					for (int sx = x1 + 2; sx < x2 - 1; sx += 5) g.fill(sx, lineY + 1, sx + 2, lineY + lineH - 1, Indicator.alpha(CUT_EDGE, a));
				}
				if (i > 0) g.fill(x1, lineY - 2, x1 + 1, lineY + lineH + 2, Indicator.alpha(0xFFFFFFFF, a));
			}
		}
		int px = lineX + (int) Math.round(lineW * pos / total);
		g.fill(px - 1, lineY - 3, px + 1, lineY + lineH + 3, Indicator.alpha(0xFFFFFFFF, a));
		// the time under the mouse
		if (mx >= lineX && mx < lineX + lineW && my >= lineY - 4 && my < lineY + lineH + 4) {
			String at = Indicator.time((long) ((mx - lineX) / lineW * total));
			int tw = this.font.width(at) + 6;
			int tx = (int) mx - tw / 2;
			Indicator.roundRect(g, tx, lineY - 16, tx + tw, lineY - 4, Indicator.alpha(Ui.PANEL, a));
			g.text(this.font, at, tx + 3, lineY - 14, Indicator.alpha(0xFFFFFFFF, a), false);
		}
	}

	private static void drawPlayIcon(GuiGraphicsExtractor g, int cx, int cy, boolean playing, int color) {
		if (playing) {
			g.fill(cx - 4, cy - 4, cx - 1, cy + 4, color);
			g.fill(cx + 1, cy - 4, cx + 4, cy + 4, color);
		} else {
			for (int i = 0; i < 8; i++) {
				int half = i < 4 ? i : 7 - i;
				g.fill(cx - 3 + i, cy - half - 1, cx - 2 + i, cy + half + 1, color);
			}
		}
	}

	// ---- input

	private boolean onLine(double x, double y) {
		return info != null && shown > 0.3f && x >= lineX - 2 && x < lineX + lineW + 2 && y >= lineY - 5 && y < lineY + lineH + 5;
	}

	private double timeAt(double x) {
		return Math.max(0, Math.min(info.seconds(), (x - lineX) / lineW * info.seconds()));
	}

	private void press(double x, double y) {
		movedAt = System.nanoTime();
		for (Hit h : List.copyOf(hits)) {
			if (h.contains(x, y)) {
				Mc.click();
				h.action().run();
				return;
			}
		}
		if (onLine(x, y) && exporter == null && player != null) {
			scrubbing = true;
			scrubAt = timeAt(x);
			player.seek(scrubAt);
			lastScrubSeek = System.nanoTime();
			return;
		}
		// the picture: play or pause
		if (player != null && exporter == null && y < barTop - 6 && y > 34) player.toggle();
	}

	private void release() {
		if (!scrubbing) return;
		scrubbing = false;
		if (player != null) player.seek(scrubAt);
		scrubAt = -1;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0) {
			pointer.heardPress();
			press(event.x(), event.y());
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (event.button() == 0) {
			pointer.heardRelease();
			release();
			return true;
		}
		return super.mouseReleased(event);
	}

	@Override
	public boolean keyPressed(KeyEvent key) {
		movedAt = System.nanoTime();
		if (player != null && exporter == null) {
			int k = key.key();
			boolean ctrl = (key.modifiers() & InputConstants.MOD_CONTROL) != 0;
			if (k == InputConstants.KEY_SPACE) {
				player.toggle();
				return true;
			} else if (k == InputConstants.KEY_LEFT) {
				player.seek(player.position() - 5);
				return true;
			} else if (k == InputConstants.KEY_RIGHT) {
				player.seek(player.position() + 5);
				return true;
			} else if (editing && k == InputConstants.KEY_S && !ctrl) {
				split();
				return true;
			} else if (editing && (k == InputConstants.KEY_DELETE || k == InputConstants.KEY_BACKSPACE)) {
				toggleCut();
				return true;
			} else if (editing && k == InputConstants.KEY_Z && ctrl) {
				undo();
				return true;
			}
		}
		return super.keyPressed(key);
	}

	@Override
	public void removed() {
		if (player != null) player.pause();
	}

	@Override
	public void onClose() {
		if (exporter != null) exporter.cancel();
		if (player != null) player.close();
		if (texture != null) texture.close();
		player = null;
		texture = null;
		if (parent instanceof RecordingsScreen r) r.reload();
		Mc.setScreen(parent);
	}
}
