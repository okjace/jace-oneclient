package company.jace.record;

/** The one public way into the recorder, for the mixin. */
public final class RecorderHook {
	private RecorderHook() {}

	public static void afterFrame() {
		Recorder.onFrame();
	}
}
