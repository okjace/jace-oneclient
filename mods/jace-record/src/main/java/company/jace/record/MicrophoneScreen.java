package company.jace.record;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Choose which microphone recordings use, and try it: "Test" listens to it (only while this screen
 * is open) and the bar shows how loud it hears you. Bluetooth microphones are marked, because
 * using one switches the headset to call mode.
 */
final class MicrophoneScreen extends Screen {
	private final Pointer pointer = new Pointer();
	private static final int ROW = 26;

	private record Hit(int x1, int y1, int x2, int y2, Runnable action) {
		boolean contains(double x, double y) {
			return x >= x1 && x < x2 && y >= y1 && y < y2;
		}
	}

	private final Screen parent;
	private volatile List<Ffmpeg.Source> sources;
	private final List<Hit> hits = new ArrayList<>();
	private String testing;
	private Process test;
	private Meter meter;
	private Path levelFile;
	private float level;
	private long last;
	private final long opened = System.nanoTime();

	MicrophoneScreen(Screen parent) {
		super(Component.literal("Microphone"));
		this.parent = parent;
		Thread t = new Thread(() -> sources = Ffmpeg.sources(), "Jace Record: list microphones");
		t.setDaemon(true);
		t.start();
	}

	private List<Ffmpeg.Source> choices() {
		List<Ffmpeg.Source> list = new ArrayList<>();
		list.add(new Ffmpeg.Source("", "The computer's default microphone"));
		List<Ffmpeg.Source> found = sources;
		if (found != null) list.addAll(found);
		return list;
	}

	private void startTest(String name) {
		stopTest();
		String ffmpeg = Ffmpeg.find();
		if (ffmpeg == null) {
			Mc.toast("Can't test", "Testing needs ffmpeg.");
			return;
		}
		String source = name.isEmpty() ? "@DEFAULT_SOURCE@" : name;
		levelFile = Path.of(System.getProperty("java.io.tmpdir"), "jace-record-test-" + ProcessHandle.current().pid() + ".txt");
		try {
			Files.deleteIfExists(levelFile);
			test = Ffmpeg.listen(ffmpeg, source, levelFile);
			meter = new Meter(levelFile);
			testing = name;
		} catch (IOException e) {
			Recorder.LOG.warn("Couldn't test the microphone", e);
			Mc.toast("Can't test", e.getMessage());
		}
	}

	private void stopTest() {
		if (test != null) test.destroy();
		if (meter != null) meter.stop();
		test = null;
		meter = null;
		testing = null;
		level = 0;
		try {
			if (levelFile != null) Files.deleteIfExists(levelFile);
		} catch (IOException ignored) {
		}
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
		long now = System.nanoTime();
		float dt = last == 0 ? 0 : Math.min(0.1f, (now - last) / 1e9f);
		last = now;
		Minecraft mc = Minecraft.getInstance();
		double mx = mc.mouseHandler.getScaledXPos(mc.getWindow());
		double my = mc.mouseHandler.getScaledYPos(mc.getWindow());
		hits.clear();
		if (test != null && !test.isAlive()) {
			stopTest();
			Mc.toast("Microphone test stopped", "ffmpeg couldn't open that microphone.");
		}

		float in = Math.min(1, (now - opened) / 180_000_000f);
		in = 1 - (1 - in) * (1 - in);
		List<Ffmpeg.Source> list = choices();
		int pw = Math.min(460, this.width - 24);
		int left = this.width / 2 - pw / 2;
		int ph = 34 + list.size() * ROW + 90;
		int top = Math.max(12, this.height / 2 - ph / 2) + Math.round((1 - in) * 8);
		int bottom = Math.min(this.height - 12, top + ph);
		Ui.panel(g, left, top, left + pw, bottom, in);
		g.text(this.font, "Microphone", left + 12, top + 12, Indicator.alpha(0xFFFFFFFF, in), false);
		String state = RecordSettings.microphone ? "On in new recordings" : "Off: turn on Microphone on the Right Shift page";
		g.text(this.font, state, left + pw - 12 - this.font.width(state), top + 12, Indicator.alpha(Ui.DIM, in), false);
		g.fill(left + 8, top + 29, left + pw - 8, top + 30, Indicator.alpha(Ui.EDGE, in));

		if (this.sources == null) {
			g.text(this.font, "Looking for microphones…", left + 12, top + 34 + ROW + 8, Indicator.alpha(Ui.GREY, in), false);
		}
		int y = top + 36;
		boolean anyBluetooth = false;
		for (Ffmpeg.Source s : list) {
			boolean chosen = s.name().equals(RecordSettings.micName);
			boolean hover = mx >= left + 8 && mx < left + pw - 8 && my >= y && my < y + ROW - 2;
			Indicator.roundRect(g, left + 8, y, left + pw - 8, y + ROW - 2,
					Indicator.alpha(chosen ? Ui.CARD_HOVER : hover ? Ui.CARD_HOVER : Ui.CARD, in));
			// a round choice mark
			int cx = left + 16;
			int cy = y + (ROW - 2) / 2 - 4;
			Indicator.roundRect(g, cx, cy, cx + 8, cy + 8, Indicator.alpha(chosen ? Ui.ACCENT : Ui.EDGE, in));
			if (chosen) g.fill(cx + 3, cy + 3, cx + 5, cy + 5, Indicator.alpha(Ui.PANEL, in));
			boolean bluetooth = RecordSettings.bluetooth(s.name());
			anyBluetooth |= bluetooth;
			int textRoom = pw - 16 - 20 - 70;
			String label = s.description();
			if (bluetooth) label += "  (Bluetooth)";
			if (this.font.width(label) > textRoom) label = this.font.plainSubstrByWidth(label, textRoom - 8) + "…";
			g.text(this.font, label, cx + 14, y + 8, Indicator.alpha(bluetooth ? 0xFFFFD27A : 0xFFFFFFFF, in), false);
			hits.add(new Hit(left + 8, y, left + pw - 80, y + ROW - 2, () -> {
				RecordSettings.micName = s.name();
				RecordSettings.save();
			}));
			// Test / Stop
			boolean testingThis = s.name().equals(testing);
			Ui.button(g, this.font, testingThis ? "Stop" : "Test", left + pw - 70, y + 2, 56, 20, mx, my, false, in);
			hits.add(new Hit(left + pw - 70, y + 2, left + pw - 14, y + 22, () -> {
				if (testingThis) stopTest();
				else startTest(s.name());
			}));
			y += ROW;
		}

		// the level of the one being tested
		int my2 = y + 6;
		float heard = meter == null ? 0 : meter.level();
		level = heard > level ? heard : Math.max(heard, level - dt * 1.6f);
		g.text(this.font, testing == null ? "Press Test and speak to try a microphone" : "Speak: the bar shows how loud it hears you",
				left + 12, my2, Indicator.alpha(Ui.GREY, in), false);
		int barX = left + 12;
		int barW = pw - 24;
		int barY = my2 + 12;
		Indicator.roundRect(g, barX, barY, barX + barW, barY + 6, Indicator.alpha(Ui.EDGE, in));
		int fill = Math.round(barW * level);
		if (fill > 3) Indicator.roundRect(g, barX, barY, barX + fill, barY + 6,
				Indicator.alpha(level > 0.92f ? Indicator.RED : Ui.ACCENT, in));
		if (anyBluetooth || RecordSettings.bluetooth(RecordSettings.micName)) {
			g.text(this.font, "Bluetooth: its microphone puts the headset in call mode,", left + 12, barY + 12,
					Indicator.alpha(0xFFFFD27A, in), false);
			g.text(this.font, "so what you hear is lower quality until the recording stops.", left + 12, barY + 22,
					Indicator.alpha(0xFFFFD27A, in), false);
		}
		Ui.button(g, this.font, "Done", left + pw - 92, bottom - 28, 80, 20, mx, my, true, in);
		hits.add(new Hit(left + pw - 92, bottom - 28, left + pw - 12, bottom - 8, this::onClose));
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
			if (h.contains(x, y)) {
				Mc.click();
				h.action().run();
				return true;
			}
		}
		return false;
	}

	@Override
	public void removed() {
		stopTest();
	}

	@Override
	public void onClose() {
		stopTest();
		Mc.setScreen(parent);
	}
}
