package company.jace.record;

import java.nio.file.Path;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

/** Opens a recording in Jace Design and says what happens next. */
final class JaceDesignScreen extends JaceScreen {
	private final String name;
	private volatile String[] lines;

	JaceDesignScreen(Screen parent, Path file) {
		super("Edit in Jace Design", parent);
		this.name = file.getFileName().toString();
		this.lines = new String[] {"Opening Jace Design…"};
		JaceDesign.open(file, this::opened);
	}

	private void opened(JaceDesign.Result result) {
		lines = switch (result) {
			case IMPORTING -> new String[] {
				"Jace Design is opening with " + name,
				"as a new video design, ready to edit.",
				"If you're not signed in, sign in and it carries on.",
			};
			case CREATE_PAGE -> new String[] {
				"Jace Design is opening on its Create page.",
				"(Update Jace Design to have the video added for you.)",
				"1. Pick a video size, such as YouTube video.",
				"2. Drag " + name + " onto your video",
				"    from the recordings folder that just opened.",
			};
			case BROWSER -> new String[] {
				"Jace Design is opening in your browser.",
				"1. Pick a video size, such as YouTube video.",
				"2. Drag " + name + " onto your video",
				"    from the recordings folder that just opened.",
			};
		};
	}

	@Override
	protected int panelWidth() {
		return Math.min(320, this.width - 24);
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
