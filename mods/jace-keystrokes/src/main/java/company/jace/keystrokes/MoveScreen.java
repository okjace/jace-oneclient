package company.jace.keystrokes;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Drag the keys to move them; scroll over them to make them bigger or smaller. */
final class MoveScreen extends Screen {
	private final Screen parent;
	private boolean dragging;
	private double grabX, grabY;

	MoveScreen(Screen parent) {
		super(Component.literal("Move keystrokes"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		addRenderableWidget(Button.builder(Component.literal("Reset"), b -> {
			Settings.x = 1f;
			Settings.y = 1f;
			Settings.scale = 1f;
			Settings.save();
		}).bounds(this.width / 2 - 102, this.height - 28, 100, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
			.bounds(this.width / 2 + 2, this.height - 28, 100, 20).build());
	}

	//#if MC >= 26.4
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		draw(graphics);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics) {
	}
	//#else
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		draw(graphics);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
	}
	//#endif

	private void draw(GuiGraphicsExtractor graphics) {
		int x = Keystrokes.left(this.width), y = Keystrokes.top(this.height);
		int w = Math.round(Keystrokes.WIDTH * Settings.scale), h = Math.round(Keystrokes.height() * Settings.scale);
		graphics.fill(x - 2, y - 2, x + w + 2, y + h + 2, 0x40FFFFFF);
		graphics.outline(x - 2, y - 2, w + 4, h + 4, 0xFFFFFFFF);
		Keystrokes.drawAt(graphics, x, y);
		graphics.centeredText(this.font, "Drag the keys to move them. Scroll over them to change their size.", this.width / 2, 12, 0xFFFFFFFF);
		graphics.centeredText(this.font, Math.round(Settings.scale * 100) + "%", this.width / 2, 24, 0xFFAAAAAA);
	}

	private boolean over(double mx, double my) {
		int x = Keystrokes.left(this.width), y = Keystrokes.top(this.height);
		int w = Math.round(Keystrokes.WIDTH * Settings.scale), h = Math.round(Keystrokes.height() * Settings.scale);
		return mx >= x - 2 && mx <= x + w + 2 && my >= y - 2 && my <= y + h + 2;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) return true;
		if (event.button() == 0 && over(event.x(), event.y())) {
			dragging = true;
			grabX = event.x() - Keystrokes.left(this.width);
			grabY = event.y() - Keystrokes.top(this.height);
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (dragging) {
			Settings.x = clamp((float) ((event.x() - grabX) / this.width * 100));
			Settings.y = clamp((float) ((event.y() - grabY) / this.height * 100));
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (dragging) {
			dragging = false;
			Settings.save();
			return true;
		}
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy) {
		if (over(mx, my) && sy != 0) {
			Settings.scale = Math.max(0.5f, Math.min(3f, Math.round((Settings.scale + (sy > 0 ? 0.1f : -0.1f)) * 10) / 10f));
			Settings.save();
			return true;
		}
		return super.mouseScrolled(mx, my, sx, sy);
	}

	private static float clamp(float percent) {
		return Math.max(0, Math.min(100, Math.round(percent * 10) / 10f));
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void onClose() {
		Mc.setScreen(parent);
	}
}
