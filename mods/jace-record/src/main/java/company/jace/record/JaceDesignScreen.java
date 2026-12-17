package company.jace.record;

import java.nio.file.Path;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Opens a recording in Jace Design and says what happens next. */
final class JaceDesignScreen extends Screen {
	private final Screen parent;
	private final String name;
	private String[] lines;

	JaceDesignScreen(Screen parent, Path file) {
		super(Component.literal("Edit in Jace Design"));
		this.parent = parent;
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
	protected void init() {
		addRenderableWidget(Button.builder(Component.literal("OK"), b -> onClose())
				.bounds(this.width / 2 - 50, this.height / 2 + 50, 100, 20).build());
	}

	//#if MC >= 26.4
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		draw(graphics);
	}
	//#else
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		draw(graphics);
	}
	//#endif

	private void draw(GuiGraphicsExtractor graphics) {
		int y = this.height / 2 - 50;
		graphics.centeredText(this.font, this.title, this.width / 2, y, 0xFFFFFFFF);
		int left = this.width / 2 - 140;
		for (int i = 0; i < lines.length; i++) {
			graphics.text(this.font, lines[i], left, y + 20 + i * 12, 0xFFFFFFFF);
		}
	}

	@Override
	public void onClose() {
		Mc.setScreen(parent);
	}
}
