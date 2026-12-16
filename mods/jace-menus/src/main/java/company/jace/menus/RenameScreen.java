package company.jace.menus;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
//#if MC >= 1.21.9
import net.minecraft.client.input.KeyEvent;
//#endif
import net.minecraft.network.chat.Component;

/** Type a new name for a button. Leave it empty to go back to the game's own name. */
final class RenameScreen extends Screen {
	private final MenuEditorScreen editor;
	private final AbstractWidget widget;
	private final MenuConfig.Tweak tweak;
	private EditBox box;

	RenameScreen(MenuEditorScreen editor, AbstractWidget widget, MenuConfig.Tweak tweak) {
		super(Component.literal("Rename button"));
		this.editor = editor;
		this.widget = widget;
		this.tweak = tweak;
	}

	@Override
	protected void init() {
		int x = this.width / 2 - 100;
		int y = this.height / 2 - 20;
		box = new EditBox(this.font, x, y, 200, 20, box, Component.literal("Button name"));
		box.setMaxLength(64);
		if (box.getValue().isEmpty()) {
			box.setValue(widget.getMessage().getString());
		}
		addRenderableWidget(box);
		addRenderableWidget(Button.builder(Component.literal("Done"), b -> done()).bounds(x, y + 28, 98, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Use the game's name"), b -> {
			box.setValue("");
			done();
		}).bounds(x + 102, y + 28, 98, 20).build());
		setInitialFocus(box);
	}

	private void done() {
		String text = box.getValue().strip();
		MenuTweaks.Original original = MenuTweaks.original(widget);
		boolean same = original != null && text.equals(original.message().getString());
		tweak.label = text.isEmpty() || same ? null : text;
		MenuTweaks.show(widget, tweak);
		editor.renamed();
		Mc.setScreen(editor);
	}

	private boolean enter(int key) {
		if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
			done();
			return true;
		}
		return false;
	}

	//#if MC >= 1.21.9
	@Override
	public boolean keyPressed(KeyEvent key) {
		return enter(key.key()) || super.keyPressed(key);
	}
	//#else
	@Override
	public boolean keyPressed(int key, int scanCode, int modifiers) {
		return enter(key) || super.keyPressed(key, scanCode, modifiers);
	}
	//#endif

	//#if MC >= 26.4
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		drawTitle(graphics);
	}
	//#elseif MC >= 26.1
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		drawTitle(graphics);
	}
	//#else
	@Override
	public void render(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.render(graphics, mouseX, mouseY, delta);
		drawTitle(graphics);
	}
	//#endif

	private void drawTitle(GuiGraphicsExtractor graphics) {
		graphics.centeredText(this.font, this.title, this.width / 2, this.height / 2 - 40, 0xFFFFFFFF);
	}

	@Override
	public void onClose() {
		Mc.setScreen(editor);
	}
}
