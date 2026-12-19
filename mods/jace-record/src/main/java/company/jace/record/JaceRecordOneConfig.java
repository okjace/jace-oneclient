package company.jace.record;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import org.polyfrost.oneconfig.api.config.v1.Config;
import org.polyfrost.oneconfig.api.config.v1.Tree;
import org.polyfrost.oneconfig.api.config.v1.annotations.Button;
import org.polyfrost.oneconfig.api.config.v1.annotations.Dropdown;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;

/**
 * Jace Record's page in OneConfig's menu (Right Shift). The settings still live in
 * config/jace-record.properties (RecordSettings); this page shows them and writes changes back.
 */
public final class JaceRecordOneConfig extends Config {
	@Dropdown(title = "Frame rate", options = {"24 a second", "30 a second", "60 a second"},
		description = "Frames a second in new recordings. 60 is smoother but works the computer harder.")
	public static int frameRate = 1;

	@Dropdown(title = "Quality", options = {"Small files (720p)", "Balanced (1080p)", "Sharp (full size)"},
		description = "How sharp new recordings are, and so how big their files get.")
	public static int quality = 1;

	@Dropdown(title = "Sound", options = {"No sound", "Computer sound", "Computer sound and microphone", "Microphone only"},
		description = "What new recordings hear (Linux, with PulseAudio or PipeWire). Computer sound is everything the computer plays. A Bluetooth headset's microphone switches the headset to its lower-quality call sound while recording.")
	public static int sound = 1;

	@Dropdown(title = "Encoding", options = {"Graphics card when it can (lighter)", "Processor (x264)"},
		description = "Where the video is made. The graphics card leaves the processor for the game; Jace Record checks it works first and uses the processor if not.")
	public static int encoder = 0;

	@Switch(title = "Red dot while recording",
		description = "Show a small red dot in the top right corner while recording. It shows in the video too.")
	public static boolean showDot = true;

	@Switch(title = "Time next to the dot",
		description = "Show how long the recording has been going, next to the red dot.")
	public static boolean showTime = true;

	@Switch(title = "Recordings button on the title screen",
		description = "Show a Recordings button on the title screen, under Edit menu.")
	public static boolean titleButton = true;

	private static JaceRecordOneConfig instance;
	/** OneConfig has loaded the page (changes before that are its own loading). */
	private static boolean ready;
	/** Something changed on the page; written to jace-record.properties on the next tick. */
	private static boolean changed;

	private JaceRecordOneConfig() {
		super("jace-record-oneconfig.json", null, "Jace Record", Category.QOL);
		for (String name : new String[] {"frameRate", "quality", "sound", "encoder", "showDot", "showTime", "titleButton"}) {
			addCallback(name, () -> changed = ready);
		}
	}

	static void create() {
		if (instance == null) {
			instance = new JaceRecordOneConfig();
			ClientTickEvents.END_CLIENT_TICK.register(client -> {
				if (changed) {
					changed = false;
					store();
				}
			});
		}
	}

	@Override
	protected void onInitialized(Tree tree) {
		super.onInitialized(tree);
		show(); // jace-record.properties is the one that counts
		ready = true;
	}

	@Button(title = "Start or stop recording", text = "Record",
		description = "The same as the record key (F8 to start with).")
	public void toggleRecording() {
		Mc.setScreen(null);
		Recorder.toggle();
	}

	@Button(title = "Recordings", text = "Open",
		description = "Your recordings: play them, or edit one in Jace Design. They're in the game folder's recordings folder.")
	public void openRecordings() {
		Mc.setScreen(new RecordingsScreen(Mc.screen()));
	}

	@Button(title = "Keys", text = "Change",
		description = "Change the record and Recordings keys (Controls, under Jace Record).")
	public void changeKeys() {
		Minecraft mc = Minecraft.getInstance();
		Mc.setScreen(new KeyBindsScreen(Mc.screen(), mc.options));
	}

	private static void show() {
		frameRate = RecordSettings.frameRate;
		quality = RecordSettings.quality;
		showDot = RecordSettings.showDot;
		showTime = RecordSettings.showTime;
		sound = RecordSettings.sound;
		encoder = RecordSettings.encoder;
		titleButton = RecordSettings.titleButton;
	}

	private static void store() {
		RecordSettings.frameRate = Math.max(0, Math.min(RecordSettings.FRAME_RATES.length - 1, frameRate));
		RecordSettings.quality = Math.max(0, Math.min(RecordSettings.QUALITIES.length - 1, quality));
		RecordSettings.showDot = showDot;
		RecordSettings.showTime = showTime;
		RecordSettings.sound = Math.max(0, Math.min(RecordSettings.SOUNDS.length - 1, sound));
		RecordSettings.encoder = Math.max(0, Math.min(RecordSettings.ENCODERS.length - 1, encoder));
		RecordSettings.titleButton = titleButton;
		RecordSettings.save();
	}
}
