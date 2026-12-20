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
	@Dropdown(title = "Recording style", options = {"Video (like OBS)", "Replay (like Flashback)"},
		description = "Video records what you see and hear, to watch and edit right in the game. Replay records the world itself with the Flashback mod, so the camera can go anywhere afterwards (worlds only; add Flashback in the launcher).")
	public static int style = 0;

	@Dropdown(title = "Frame rate", options = {"24 a second", "30 a second", "60 a second"},
		description = "Frames a second in new recordings. 60 is smoother but works the computer harder.")
	public static int frameRate = 1;

	@Dropdown(title = "Quality", options = {"Small files (720p)", "Balanced (1080p)", "Sharp (full size)"},
		description = "How sharp new recordings are, and so how big their files get.")
	public static int quality = 1;

	@Switch(title = "Computer sound",
		description = "Record everything the computer plays: the game, music, a call (Linux, with PulseAudio or PipeWire).")
	public static boolean computerSound = true;

	@Switch(title = "Microphone",
		description = "Record your voice too. Choose which microphone below; the mute key (F9 to start with) mutes it while recording. A Bluetooth headset's microphone switches the headset to call mode while recording, so everything you hear in it sounds lower quality until the recording stops. That's how Bluetooth works, not a fault; a wired or USB microphone (or your laptop's) avoids it.")
	public static boolean microphone = false;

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
		for (String name : new String[] {"style", "frameRate", "quality", "computerSound", "microphone", "encoder", "showDot", "showTime", "titleButton"}) {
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
		description = "Your recordings: watch them full screen, trim them, or edit one in Jace Design. They're in the game folder's recordings folder.")
	public void openRecordings() {
		Mc.setScreen(new RecordingsScreen(Mc.screen()));
	}

	@Button(title = "Which microphone", text = "Choose",
		description = "Pick a microphone and try it: the bar shows how loud it hears you. Bluetooth ones are marked.")
	public void chooseMicrophone() {
		Mc.setScreen(new MicrophoneScreen(Mc.screen()));
	}

	@Button(title = "Keys", text = "Change",
		description = "Change the record, Recordings and microphone mute keys (Controls, under Jace Record).")
	public void changeKeys() {
		Minecraft mc = Minecraft.getInstance();
		Mc.setScreen(new KeyBindsScreen(Mc.screen(), mc.options));
	}

	static void refresh() {
		boolean was = ready;
		ready = false;
		show();
		ready = was;
	}

	private static void show() {
		style = Math.max(0, RecordSettings.style);
		frameRate = RecordSettings.frameRate;
		quality = RecordSettings.quality;
		showDot = RecordSettings.showDot;
		showTime = RecordSettings.showTime;
		computerSound = RecordSettings.computerSound;
		microphone = RecordSettings.microphone;
		encoder = RecordSettings.encoder;
		titleButton = RecordSettings.titleButton;
	}

	private static void store() {
		// only once the player has chosen (here or when first asked)
		if (RecordSettings.style >= 0 || style != 0) RecordSettings.style = Math.max(0, Math.min(1, style));
		RecordSettings.frameRate = Math.max(0, Math.min(RecordSettings.FRAME_RATES.length - 1, frameRate));
		RecordSettings.quality = Math.max(0, Math.min(RecordSettings.QUALITIES.length - 1, quality));
		RecordSettings.showDot = showDot;
		RecordSettings.showTime = showTime;
		RecordSettings.computerSound = computerSound;
		RecordSettings.microphone = microphone;
		RecordSettings.encoder = Math.max(0, Math.min(RecordSettings.ENCODERS.length - 1, encoder));
		RecordSettings.titleButton = titleButton;
		RecordSettings.save();
	}
}
