package company.jace.screenshots;

import java.nio.file.Path;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The options key (B): what to do with the latest screenshot, as real buttons. */
final class ShotScreen extends Screen {
	private final Screen parent;
	private final Path file;
	private String note;

	ShotScreen(Screen parent, Path file) {
		super(Component.literal("Screenshot"));
		this.parent = parent;
		this.file = file;
	}

	@Override
	protected void init() {
		int x = this.width / 2 - 100, y = this.height / 2 - 50;
		if (file != null) {
			addRenderableWidget(Button.builder(Component.literal("Copy the picture"), b -> Actions.copy(file, t -> note = t))
				.bounds(x, y, 200, 20).build());
			addRenderableWidget(Button.builder(Component.literal("Share to Jace Social"), b -> Mc.setScreen(new ShareScreen(this, file)))
				.bounds(x, y + 24, 200, 20).build());
			addRenderableWidget(Button.builder(Component.literal("Open in Jace Design"), b -> Actions.jaceDesign(file, t -> note = t))
				.bounds(x, y + 48, 200, 20).build());
		}
		addRenderableWidget(Button.builder(Component.literal("Open the screenshots folder"), b -> Actions.openFolder())
			.bounds(x, y + 72, 200, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
			.bounds(x, y + 104, 200, 20).build());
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
		int y = this.height / 2 - 80;
		graphics.centeredText(this.font, this.title, this.width / 2, y, 0xFFFFFFFF);
		String name = file == null ? "No screenshot yet. Take one with F2." : file.getFileName().toString();
		graphics.centeredText(this.font, name, this.width / 2, y + 12, 0xFFAAAAAA);
		if (note != null) graphics.centeredText(this.font, note, this.width / 2, this.height / 2 + 80, 0xFF8AB4FF);
	}

	@Override
	public void onClose() {
		Mc.setScreen(parent);
	}
}
