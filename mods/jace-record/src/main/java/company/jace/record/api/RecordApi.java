package company.jace.record.api;

import company.jace.record.RecorderHook;
import net.minecraft.client.gui.screens.Screen;

/**
 * Jace Record for other mods (Jace Menus' lobby Record button calls these by reflection when
 * jace_record is loaded). Call them on the game's thread.
 */
public final class RecordApi {
	private RecordApi() {}

	/** True while a recording is going. */
	public static boolean isRecording() {
		return RecorderHook.isRecording();
	}

	/** Starts recording, or stops and saves the recording that's going. */
	public static void toggleRecording() {
		RecorderHook.toggle();
	}

	/** Opens the Recordings screen; Done goes back to parent (may be null). */
	public static void openRecordings(Screen parent) {
		RecorderHook.openRecordings(parent);
	}
}
