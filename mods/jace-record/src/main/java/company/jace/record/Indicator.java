package company.jace.record;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * The recording indicator: a small pill in the top right corner, in OneClient's dark look. It
 * slides in when recording starts (with a hint for the key that stops it), shows a pulsing red dot,
 * the time and, with a microphone, how loud it hears you; then "Saving" and "Saved" when it stops.
 */
final class Indicator {
	private Indicator() {}

	static final int PANEL = 0xE61C2347;
	static final int EDGE = 0xF02A3670;
	static final int ACCENT = 0xFF7C9CFF;
	static final int RED = 0xFFE5322D;
	static final int GREEN = 0xFF4CC38A;
	static final int TEXT = 0xFFFFFFFF;
	static final int GREY = 0xFFAFB8D6;

	private static final long HINT_NANOS = 3_000_000_000L;
	private static final long NOTICE_NANOS = 3_500_000_000L;
	private static final long SLIDE_NANOS = 220_000_000L;

	private static String noticeTitle;
	private static String noticeText;
	private static int noticeColor;
	private static long noticeAt;

	static final int HEIGHT = 16;
	/** How wide the pill was last drawn, before scaling (for the HUD editor's box). */
	private static float lastWidth = 60;

	private static boolean wasShown;
	private static long shownAt;
	private static float width;
	private static float level;
	private static long last;

	/** A short message in the pill, such as "Saved", which slides away by itself. */
	static void notice(String title, String text, int dotColor) {
		noticeTitle = title;
		noticeText = text;
		noticeColor = dotColor;
		noticeAt = System.nanoTime();
	}

	static String time(long s) {
		return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
				: String.format("%d:%02d", s / 60, s % 60);
	}

	/** The pill's width before scaling. */
	static float width() {
		return lastWidth;
	}

	private static int guiWidth() {
		return Minecraft.getInstance().getWindow().getGuiScaledWidth();
	}

	private static int guiHeight() {
		return Minecraft.getInstance().getWindow().getGuiScaledHeight();
	}

	/** Where the pill's left edge is: where it was put in the HUD editor, else the top right corner. */
	static float left() {
		float w = lastWidth * RecordSettings.hudScale;
		if (Float.isNaN(RecordSettings.hudX)) return guiWidth() - 4 - w;
		return Math.max(0, Math.min(guiWidth() - w, RecordSettings.hudX));
	}

	static float top() {
		float h = HEIGHT * RecordSettings.hudScale;
		if (Float.isNaN(RecordSettings.hudY)) return 4;
		return Math.max(0, Math.min(guiHeight() - h, RecordSettings.hudY));
	}

	static void draw(GuiGraphicsExtractor g) {
		long now = System.nanoTime();
		float dt = last == 0 ? 0 : Math.min(0.1f, (now - last) / 1e9f);
		last = now;
		boolean recording = Recorder.recording();
		boolean saving = Recorder.saving();
		long noticeAge = now - noticeAt;
		boolean notice = noticeTitle != null && noticeAge < NOTICE_NANOS && !recording && !saving;
		// in OneConfig's HUD editor it shows, so it can be moved
		boolean preview = !recording && !saving && !notice && RecordSettings.showDot && OneConfigPage.editing();
		// while recording the pill is in the video too, so "Red dot while recording" off means nothing at all
		boolean shown = recording ? RecordSettings.showDot : saving || notice || preview;
		if (!shown) {
			wasShown = false;
			width = 0;
			return;
		}
		if (!wasShown) {
			wasShown = true;
			shownAt = now;
		}
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;

		// what goes in the pill
		int dot;
		float dotAlpha = 1;
		String main;
		int mainColor = TEXT;
		String hint = null;
		boolean mic = false;
		if (preview) {
			dot = RED;
			main = RecordSettings.showTime ? "0:42" : "REC";
			mic = RecordSettings.microphone;
		} else if (recording && !Recorder.rolling()) {
			dot = ACCENT;
			dotAlpha = 0.35f + 0.65f * pulse(now, 0.6);
			main = "Starting";
		} else if (recording) {
			dot = RED;
			dotAlpha = 0.55f + 0.45f * pulse(now, 1.0);
			main = RecordSettings.showTime ? time(Recorder.seconds()) : "REC";
			mic = Recorder.hasMic();
			long since = now - Recorder.changedAt;
			if (since < HINT_NANOS) hint = JaceRecord.keyName(JaceRecord.recordKey).getString() + " stops";
		} else if (saving) {
			dot = ACCENT;
			dotAlpha = 0.35f + 0.65f * pulse(now, 0.8);
			main = "Saving" + ".".repeat((int) (now / 350_000_000L % 4));
			mainColor = GREY;
		} else {
			dot = noticeColor;
			main = noticeTitle;
			hint = noticeText;
		}

		int pad = 6;
		int target = pad + 6 + 5 + font.width(main) + pad;
		boolean muted = !preview && Recorder.micMuted();
		if (mic) target += 8 + 4 + (muted ? font.width("Muted") : 18);
		if (hint != null) target += 6 + font.width(hint);
		// the pill grows and shrinks smoothly rather than jumping
		width = width == 0 ? target : width + (target - width) * Math.min(1, dt * 14);
		int w = Math.round(width);
		lastWidth = w;

		// slide in from above; a notice slides back out at its end
		float in = ease(Math.min(1, (now - shownAt) / (float) SLIDE_NANOS));
		float out = notice ? ease(Math.max(0, Math.min(1, (NOTICE_NANOS - noticeAge) / (float) SLIDE_NANOS))) : 1;
		float show = Math.min(in, out);
		int h = HEIGHT;
		float a = show;
		// drawn at (0, 0), moved and scaled to where the HUD editor put it
		float scale = RecordSettings.hudScale;
		g.pose().pushMatrix();
		g.pose().translate(left(), top() - (1 - show) * 10 * scale);
		g.pose().scale(scale, scale);
		int x = 0;
		int y = 0;

		// the pill: a rounded panel with a thin edge
		roundRect(g, x - 1, y - 1, x + w + 1, y + h + 1, alpha(EDGE, a));
		roundRect(g, x, y, x + w, y + h, alpha(PANEL, a));

		int cx = x + pad;
		int cy = y + (h - 6) / 2;
		roundDot(g, cx, cy, alpha(dot, a * dotAlpha));
		cx += 6 + 5;
		int ty = y + (h - 8) / 2 + 1;
		g.text(font, main, cx, ty, alpha(mainColor, a), false);
		cx += font.width(main);

		if (mic) {
			cx += 8;
			drawMic(g, cx, y + 3, alpha(muted ? RED : GREY, a));
			cx += 4 + 4;
			if (muted) {
				g.text(font, "Muted", cx, ty, alpha(RED, a), false);
			} else {
				// rises at once, falls gently, so a word shows as a movement and not a flicker
				float heard = preview ? 0.35f + 0.25f * pulse(now, 0.7) : Recorder.micLevel();
				level = heard > level ? heard : Math.max(heard, level - dt * 1.6f);
				int mw = 18;
				int my = y + h / 2 - 1;
				g.fill(cx, my, cx + mw, my + 3, alpha(EDGE, a));
				int filled = Math.round(mw * level);
				if (filled > 0) g.fill(cx, my, cx + filled, my + 3, alpha(level > 0.92f ? RED : ACCENT, a));
			}
		}
		if (hint != null) {
			long since = recording ? now - Recorder.changedAt : noticeAge;
			float fade = recording ? Math.min(1, (HINT_NANOS - since) / 400_000_000f) : 1;
			cx += 6;
			if (cx + font.width(hint) <= x + w - pad + 1) g.text(font, hint, cx, ty, alpha(GREY, a * fade), false);
		}
		g.pose().popMatrix();
	}

	/** A small microphone: a rounded head on a stand. */
	private static void drawMic(GuiGraphicsExtractor g, int x, int y, int color) {
		g.fill(x + 1, y, x + 3, y + 1, color);
		g.fill(x, y + 1, x + 4, y + 5, color);
		g.fill(x + 1, y + 5, x + 3, y + 6, color);
		g.fill(x + 1, y + 7, x + 3, y + 8, color);
		g.fill(x + 1, y + 9, x + 3, y + 10, color);
		g.fill(x, y + 9, x + 4, y + 10, color);
	}

	private static void roundDot(GuiGraphicsExtractor g, int x, int y, int color) {
		g.fill(x + 1, y, x + 5, y + 6, color);
		g.fill(x, y + 1, x + 1, y + 5, color);
		g.fill(x + 5, y + 1, x + 6, y + 5, color);
	}

	static void roundRect(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, int color) {
		g.fill(x1 + 2, y1, x2 - 2, y2, color);
		g.fill(x1 + 1, y1 + 1, x1 + 2, y2 - 1, color);
		g.fill(x2 - 2, y1 + 1, x2 - 1, y2 - 1, color);
		g.fill(x1, y1 + 2, x1 + 1, y2 - 2, color);
		g.fill(x2 - 1, y1 + 2, x2, y2 - 2, color);
	}

	private static float pulse(long now, double perSecond) {
		return (float) (0.5 + 0.5 * Math.cos(now / 1e9 * Math.PI * 2 * perSecond));
	}

	private static float ease(float t) {
		float u = 1 - t;
		return 1 - u * u * u;
	}

	static int alpha(int color, float a) {
		int base = color >>> 24;
		int na = Math.max(0, Math.min(255, Math.round(base * a)));
		return na << 24 | color & 0xFFFFFF;
	}
}
