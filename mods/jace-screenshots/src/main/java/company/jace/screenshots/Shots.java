package company.jace.screenshots;

import java.io.File;
import java.nio.file.Path;

import net.minecraft.client.Minecraft;

/** The screenshot being taken and the latest one saved. */
public final class Shots {
	private Shots() {}

	/** The file the screenshot being taken goes to (set on the render thread). */
	private static volatile File pending;
	/** The latest screenshot, once written (game thread). */
	static Path latest;

	/** From Screenshot.grab: a name given, or null when the game picks one (named comes next). */
	public static void starting(File gameDir, String name) {
		pending = name == null ? null : new File(new File(gameDir, "screenshots"), name);
	}

	public static void named(File file) {
		pending = file;
	}

	/** The picture is written (or failed): runs on the game's file thread. */
	public static void saved() {
		File file = pending;
		pending = null;
		if (file == null || !file.isFile()) return;
		Minecraft.getInstance().execute(() -> {
			latest = file.toPath();
			if (Settings.autoCopy) Actions.copy(latest, ShotToast::status);
			if (Settings.popup) ShotToast.show(latest);
		});
	}

	/** The screenshots folder of this game. */
	static Path folder() {
		return Minecraft.getInstance().gameDirectory.toPath().resolve("screenshots");
	}
}
