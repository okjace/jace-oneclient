package company.jace.record;

import net.minecraft.client.gui.screens.Screen;

/** The public ways into the recorder, for the mixin and company.jace.record.api.RecordApi. */
public final class RecorderHook {
	private RecorderHook() {}

	public static void afterFrame() {
		Recorder.onFrame();
	}

	public static boolean isRecording() {
		return Recorder.recording() || Flashback.recording();
	}

	public static void toggle() {
		Recorder.toggle();
	}

	public static void openRecordings(Screen parent) {
		Mc.setScreen(new RecordingsScreen(parent));
	}
}
