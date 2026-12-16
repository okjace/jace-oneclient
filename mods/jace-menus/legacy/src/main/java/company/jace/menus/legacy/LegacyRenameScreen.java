package company.jace.menus.legacy;

import org.lwjgl.input.Keyboard;

import company.jace.menus.MenuConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;

/** Type a new name for a button (1.8.9). Leave it empty to go back to the game's own name. */
final class LegacyRenameScreen extends Screen {
	private static final int DONE = 1, GAME_NAME = 2;

	private final Screen editor;
	private final ButtonWidget button;
	private final MenuConfig.Tweak tweak;
	private TextFieldWidget box;

	LegacyRenameScreen(Screen editor, ButtonWidget button, MenuConfig.Tweak tweak) {
		this.editor = editor;
		this.button = button;
		this.tweak = tweak;
	}

	@Override
	public void init() {
		Keyboard.enableRepeatEvents(true);
		int x = this.width / 2 - 100;
		int y = this.height / 2 - 20;
		String text = box == null ? button.message : box.getText();
		box = new TextFieldWidget(0, this.textRenderer, x, y, 200, 20);
		box.setMaxLength(64);
		box.setText(text);
		box.setFocused(true);
		buttons.clear();
		buttons.add(new ButtonWidget(DONE, x, y + 28, 98, 20, "Done"));
		buttons.add(new ButtonWidget(GAME_NAME, x + 102, y + 28, 98, 20, "Use the game's name"));
	}

	@Override
	public void removed() {
		Keyboard.enableRepeatEvents(false);
	}

	@Override
	public void tick() {
		box.tick();
	}

	@Override
	protected void buttonClicked(ButtonWidget clicked) {
		if (clicked.id == GAME_NAME) {
			box.setText("");
		}
		done();
	}

	private void done() {
		String text = box.getText().trim();
		LegacyTweaks.Original original = LegacyTweaks.original(button);
		boolean same = original != null && text.equals(original.message);
		tweak.label = text.isEmpty() || same ? null : text;
		LegacyTweaks.show(button, tweak);
		MenuConfig.save();
		Minecraft.getInstance().openScreen(editor);
	}

	@Override
	protected void keyPressed(char character, int key) {
		if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
			done();
		} else if (key == Keyboard.KEY_ESCAPE) {
			Minecraft.getInstance().openScreen(editor);
		} else {
			box.keyPressed(character, key);
		}
	}

	@Override
	protected void mouseClicked(int x, int y, int mouseButton) {
		super.mouseClicked(x, y, mouseButton);
		box.mouseClicked(x, y, mouseButton);
	}

	@Override
	public void render(int mouseX, int mouseY, float delta) {
		renderBackground();
		drawCenteredString(this.textRenderer, "Rename button", this.width / 2, this.height / 2 - 40, 0xFFFFFFFF);
		box.render();
		super.render(mouseX, mouseY, delta);
	}
}
