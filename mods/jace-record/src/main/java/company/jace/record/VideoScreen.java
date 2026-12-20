package company.jace.record;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import com.mojang.blaze3d.Blaze3D;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/**
 * Watch a recording in the game, and edit it: split it at the playhead, cut parts out (and keep
 * them again), undo, then export the parts you kept as a new video beside the original.
 * Space plays and pauses, the arrow keys skip 5 seconds; while editing, S splits, Delete cuts the
 * part under the playhead and Ctrl+Z undoes.
 */
final class VideoScreen extends JaceScreen {
	private static final int CUT = 0xFF4A2433;
	private static final int CUT_EDGE = 0xFF7A3346;

	private final Path file;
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

	private boolean scrubbing;
	private double scrubAt = -1;
	private long lastScrubSeek;
	// the timeline, as last drawn
	private int lineX;
	private int lineY;
	private int lineW;
	private int lineH;

	VideoScreen(Screen parent, Path file, boolean edit) {
		super(file.getFileName().toString().replaceFirst("(?i)\\.mp4$", ""), parent);
		this.file = file;
		this.editing = edit;
		String ffmpeg = Ffmpeg.find();
		if (ffmpeg == null) {
			problem = "Watching and editing need ffmpeg. Install it, then try again.";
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
				if (!edit) player.play();
			});
		}, "Jace Record: open video");
		t.setDaemon(true);
		t.start();
	}

	@Override
	protected int panelWidth() {
		return this.width - 24;
	}

	@Override
	protected int panelHeight() {
		return this.height - 24;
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
			exported = "Cut a part out first: the video is all still there.";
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

	@Override
	protected void content(GuiGraphicsExtractor g, double mx, double my, float a) {
		int l = left();
		int t = top();
		int w = panelWidth();
		int h = panelHeight();
		button(g, "Close", l + w - 12 - 60, t + 5, 60, mx, my, false, a, this::onClose);
		String mode = editing ? "Editing" : "";
		if (!mode.isEmpty()) {
			int tw = this.font.width(this.title.getString());
			g.text(this.font, mode, l + 12 + tw + 10, t + 12, Indicator.alpha(Ui.ACCENT, a), false);
		}

		// keep to the kept parts while editing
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

		// the picture
		int controls = 56;
		int vx = l + 12;
		int vy = t + 36;
		int vw = w - 24;
		int vh = h - 36 - controls - 8;
		g.fill(vx, vy, vx + vw, vy + vh, Indicator.alpha(0xFF0A0E1F, a));
		if (texture != null && player != null) {
			byte[] f = player.takeFrame();
			if (f != null) texture.upload(f);
			float scale = Math.min(vw / (float) player.width, vh / (float) player.height);
			int dw = Math.round(player.width * scale);
			int dh = Math.round(player.height * scale);
			texture.draw(g, vx + (vw - dw) / 2, vy + (vh - dh) / 2, dw, dh);
		} else {
			String text = problem != null ? problem : "Opening…";
			g.centeredText(this.font, text, vx + vw / 2, vy + vh / 2 - 4, Indicator.alpha(problem != null ? 0xFFFF7070 : Ui.GREY, a));
		}
		if (info == null || player == null) return;

		// play, time, timeline, sound
		int cy = t + h - controls;
		boolean playing = player.playing();
		VideoPlayer pl = player;
		button(g, "", l + 12, cy, 20, mx, my, true, a, pl::toggle);
		drawPlayIcon(g, l + 22, cy + 10, playing, Indicator.alpha(Ui.ON_ACCENT, a));
		double pos = scrubAt >= 0 ? scrubAt : player.position();
		String time = Indicator.time((long) pos) + " / " + Indicator.time(Math.round(info.seconds()));
		g.text(this.font, time, l + 40, cy + 6, Indicator.alpha(0xFFFFFFFF, a), false);
		int soundW = 52;
		lineX = l + 40 + this.font.width("00:00 / 00:00") + 12;
		lineW = l + w - 12 - soundW - 8 - lineX;
		lineH = editing ? 14 : 6;
		lineY = cy + 10 - lineH / 2;
		drawTimeline(g, pos, mx, my, a);
		String sound = !info.sound() ? "No sound" : VideoPlayer.volume > 0 ? "Sound" : "Muted";
		button(g, sound, l + w - 12 - soundW, cy, soundW, mx, my, false, a, () -> {
			if (!info.sound()) return;
			VideoPlayer.volume = VideoPlayer.volume > 0 ? 0 : 1;
			if (player.playing()) player.seek(player.position());
		});

		// the second row
		int by = cy + 26;
		if (!editing) {
			int x = l + 12;
			button(g, "Edit", x, by, 60, mx, my, true, a, () -> {
				editing = true;
				player.pause();
			});
			x += 64;
			int jw = this.font.width("Edit in Jace Design") + 16;
			button(g, "Edit in Jace Design", x, by, jw, mx, my, false, a, () -> {
				player.pause();
				Mc.setScreen(new JaceDesignScreen(this, file));
			});
			x += jw + 4;
			int ow = this.font.width("Open in video player") + 16;
			button(g, "Open in video player", x, by, ow, mx, my, false, a, () -> {
				player.pause();
				Blaze3D.openPath(file);
			});
			return;
		}
		if (exporter != null) {
			int pw = Math.min(260, w - 24 - 90);
			Indicator.roundRect(g, l + 12, by + 7, l + 12 + pw, by + 13, Indicator.alpha(Ui.EDGE, a));
			int done = Math.round(pw * exporter.progress());
			if (done > 3) Indicator.roundRect(g, l + 12, by + 7, l + 12 + done, by + 13, Indicator.alpha(Ui.ACCENT, a));
			g.text(this.font, "Exporting " + Math.round(exporter.progress() * 100) + "%", l + 12 + pw + 8, by + 6,
					Indicator.alpha(Ui.GREY, a), false);
			Exporter e = exporter;
			button(g, "Cancel", l + w - 12 - 70, by, 70, mx, my, false, a, () -> {
				e.cancel();
			});
			return;
		}
		int x = l + 12;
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
		int room = l + w - 12 - 70 - 4 - 60 - 8 - (x + 4);
		if (this.font.width(status) > room) status = this.font.plainSubstrByWidth(status, Math.max(0, room - 8)) + "…";
		g.text(this.font, status, x + 4, by + 6, Indicator.alpha(exported != null && exportedFile == null ? 0xFFFFD27A : Ui.GREY, a), false);
		button(g, "Done", l + w - 12 - 70 - 4 - 60, by, 60, mx, my, false, a, () -> editing = false);
		button(g, "Export", l + w - 12 - 70, by, 70, mx, my, true, a, this::export);
	}

	private void drawTimeline(GuiGraphicsExtractor g, double pos, double mx, double my, float a) {
		double total = Math.max(0.001, info.seconds());
		if (!editing) {
			Indicator.roundRect(g, lineX, lineY, lineX + lineW, lineY + lineH, Indicator.alpha(Ui.EDGE, a));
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
		return info != null && x >= lineX - 2 && x < lineX + lineW + 2 && y >= lineY - 5 && y < lineY + lineH + 5;
	}

	private double timeAt(double x) {
		return Math.max(0, Math.min(info.seconds(), (x - lineX) / lineW * info.seconds()));
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0 && onLine(event.x(), event.y()) && exporter == null) {
			scrubbing = true;
			scrubAt = timeAt(event.x());
			player.seek(scrubAt);
			lastScrubSeek = System.nanoTime();
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (scrubbing) {
			scrubAt = timeAt(event.x());
			// a new picture at most a few times a second while dragging
			if (System.nanoTime() - lastScrubSeek > 120_000_000L) {
				lastScrubSeek = System.nanoTime();
				player.seek(scrubAt);
			}
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (scrubbing) {
			scrubbing = false;
			player.seek(scrubAt);
			scrubAt = -1;
			return true;
		}
		return super.mouseReleased(event);
	}

	@Override
	public boolean keyPressed(KeyEvent key) {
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
		super.onClose();
	}
}
