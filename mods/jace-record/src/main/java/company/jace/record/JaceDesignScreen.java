package company.jace.record;

import java.nio.file.Path;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

/**
 * Edit sends a recording to Jace Design. With a Jace Design that can take it, the video arrives
 * there as a new video design by itself and only a notification says so; otherwise this window
 * explains the one step left.
 */
final class JaceDesignScreen extends JaceScreen {
	private final String[] lines;

	/** Edit: opens the recording in Jace Design. */
	static void edit(Screen from, Path file) {
		String name = file.getFileName().toString();
		Mc.toast("Opening Jace Design", name);
		JaceDesign.open(file, result -> {
			if (result == JaceDesign.Result.IMPORTING) {
				Mc.toast("Opening in Jace Design", name + " becomes a new video design there.");
			} else {
				Mc.setScreen(new JaceDesignScreen(Mc.screen(), name, result));
			}
		});
	}

	private JaceDesignScreen(Screen parent, String name, JaceDesign.Result result) {
		super("Edit in Jace Design", parent);
		lines = switch (result) {
			case IMPORTING -> new String[] {"Jace Design is opening with " + name + "."};
			case CREATE_PAGE -> new String[] {
				"Jace Design is opening on its Create page.",
				"Update Jace Design to have recordings added for you.",
				"Until then: pick a video size, such as YouTube video,",
				"then drag " + name,
				"onto it from the recordings folder that just opened.",
			};
			case BROWSER -> new String[] {
				"Jace Design is opening in your browser.",
				"Install the Jace Design app to have recordings added for you.",
				"Until then: pick a video size, such as YouTube video,",
				"then drag " + name,
				"onto it from the recordings folder that just opened.",
			};
		};
	}

	@Override
	protected int panelWidth() {
		return Math.min(360, this.width - 24);
	}

	@Override
	protected int panelHeight() {
		return 40 + 5 * 12 + 36;
	}

	@Override
	protected void content(GuiGraphicsExtractor g, double mx, double my, float a) {
		String[] shown = lines;
		for (int i = 0; i < shown.length; i++) {
			g.text(this.font, shown[i], left() + 12, top() + 40 + i * 12, Indicator.alpha(i == 0 ? 0xFFFFFFFF : Ui.GREY, a), false);
		}
		button(g, "OK", left() + panelWidth() - 12 - 80, top() + panelHeight() - 28, 80, mx, my, true, a, this::onClose);
	}
}
