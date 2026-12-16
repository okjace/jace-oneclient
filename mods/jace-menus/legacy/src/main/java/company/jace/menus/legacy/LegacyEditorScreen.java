package company.jace.menus.legacy;

import java.util.ArrayList;
import java.util.List;

import org.lwjgl.input.Keyboard;

import company.jace.menus.MenuConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;

/**
 * The menu editor (1.8.9): the menu stays where it is, and each of its buttons gets a frame.
 * Click a button to pick it, drag to move it, and use the buttons at the bottom (or H, R,
 * Backspace and the arrow keys) to hide, rename or reset it.
 */
final class LegacyEditorScreen extends Screen {
	private static final int SELECTED = 0xFFFFD54A;
	private static final int FRAME = 0xA0FFFFFF;
	private static final int HIDDEN = 0x80FF5555;
	private static final int HIDE = 1, RENAME = 2, RESET = 3, DONE = 4;

	private final Screen parent;
	private final String screenKey;
	private ButtonWidget selected;
	private boolean dragging;
	private int grabX;
	private int grabY;
	private ButtonWidget hideButton, renameButton, resetButton;

	LegacyEditorScreen(Screen parent) {
		this.parent = parent;
		this.screenKey = LegacyTweaks.screenKey(parent);
	}

	/** The menu's own buttons, without Edit menu. */
	private List<ButtonWidget> targets() {
		List<ButtonWidget> list = new ArrayList<>();
		for (ButtonWidget button : LegacyTweaks.buttons(parent)) {
			if (button.id != LegacyTweaks.EDIT_ID && LegacyTweaks.original(button) != null) {
				list.add(button);
			}
		}
		return list;
	}

	@Override
	public void init() {
		buttons.clear();
		int y = this.height - 24;
		int x = this.width / 2 - 166;
		hideButton = new ButtonWidget(HIDE, x, y, 80, 20, "Hide");
		renameButton = new ButtonWidget(RENAME, x + 84, y, 80, 20, "Rename");
		resetButton = new ButtonWidget(RESET, x + 168, y, 80, 20, "Reset");
		buttons.add(hideButton);
		buttons.add(renameButton);
		buttons.add(resetButton);
		buttons.add(new ButtonWidget(DONE, x + 252, y, 80, 20, "Done"));
		if (selected != null && !targets().contains(selected)) {
			selected = null;
		}
		updateButtons();
	}

	private void updateButtons() {
		boolean picked = selected != null;
		hideButton.active = picked;
		renameButton.active = picked;
		resetButton.active = picked;
		hideButton.message = picked && tweak(selected).hidden ? "Show" : "Hide";
	}

	private MenuConfig.Tweak tweak(ButtonWidget button) {
		return MenuConfig.get().edit(screenKey, LegacyTweaks.original(button).key);
	}

	private static boolean inside(ButtonWidget button, int x, int y) {
		return x >= button.x && y >= button.y
			&& x < button.x + LegacyTweaks.width(button) && y < button.y + LegacyTweaks.height(button);
	}

	@Override
	public void render(int mouseX, int mouseY, float delta) {
		parent.render(mouseX, mouseY, delta); // the menu itself
		for (ButtonWidget button : targets()) {
			boolean hidden = tweak(button).hidden;
			int x = button.x, y = button.y, w = LegacyTweaks.width(button), h = LegacyTweaks.height(button);
			if (hidden) {
				fill(x, y, x + w, y + h, 0x60000000);
				drawCenteredString(this.textRenderer, button.message, x + w / 2, y + (h - 8) / 2, 0xFF999999);
			}
			int color = button == selected ? SELECTED : hidden ? HIDDEN : FRAME;
			frame(x - 1, y - 1, w + 2, h + 2, color);
		}
		fill(0, 0, this.width, 22, 0xC0000000);
		String help = selected == null
			? "Click a button to change it. Drag to move it."
			: "Drag or use the arrow keys to move it. H hides it, R renames it, Backspace resets it.";
		drawCenteredString(this.textRenderer, help, this.width / 2, 7, 0xFFFFFFFF);
		fill(0, this.height - 28, this.width, this.height, 0xC0000000);
		super.render(mouseX, mouseY, delta);
	}

	private static void frame(int x, int y, int w, int h, int color) {
		fill(x, y, x + w, y + 1, color);
		fill(x, y + h - 1, x + w, y + h, color);
		fill(x, y, x + 1, y + h, color);
		fill(x + w - 1, y, x + w, y + h, color);
	}

	@Override
	protected void buttonClicked(ButtonWidget button) {
		switch (button.id) {
			case HIDE: toggleHidden(); break;
			case RENAME: rename(); break;
			case RESET: reset(); break;
			case DONE: close(); break;
			default: break;
		}
	}

	@Override
	protected void mouseClicked(int x, int y, int mouseButton) {
		for (ButtonWidget button : buttons) {
			if (button.active && button.visible && inside(button, x, y)) {
				super.mouseClicked(x, y, mouseButton);
				return;
			}
		}
		if (mouseButton != 0 || y >= this.height - 28 || y < 22) {
			return;
		}
		List<ButtonWidget> list = targets();
		for (int i = list.size() - 1; i >= 0; i--) {
			ButtonWidget button = list.get(i);
			if (inside(button, x, y)) {
				selected = button;
				dragging = true;
				grabX = x - button.x;
				grabY = y - button.y;
				updateButtons();
				return;
			}
		}
		selected = null;
		updateButtons();
	}

	@Override
	protected void mouseDragged(int x, int y, int mouseButton, long time) {
		if (dragging && selected != null) {
			moveTo(x - grabX, y - grabY);
		}
	}

	@Override
	protected void mouseReleased(int x, int y, int mouseButton) {
		if (dragging) {
			dragging = false;
			MenuConfig.save();
		}
		super.mouseReleased(x, y, mouseButton);
	}

	@Override
	protected void keyPressed(char character, int key) {
		if (key == Keyboard.KEY_ESCAPE) {
			close();
			return;
		}
		if (selected == null) {
			return;
		}
		int step = Screen.isShiftDown() ? 10 : 1;
		switch (key) {
			case Keyboard.KEY_H: toggleHidden(); break;
			case Keyboard.KEY_R: rename(); break;
			case Keyboard.KEY_BACK: case Keyboard.KEY_DELETE: reset(); break;
			case Keyboard.KEY_LEFT: nudge(-step, 0); break;
			case Keyboard.KEY_RIGHT: nudge(step, 0); break;
			case Keyboard.KEY_UP: nudge(0, -step); break;
			case Keyboard.KEY_DOWN: nudge(0, step); break;
			default: break;
		}
	}

	private void nudge(int dx, int dy) {
		moveTo(selected.x + dx, selected.y + dy);
		MenuConfig.save();
	}

	private void moveTo(int x, int y) {
		x = Math.max(0, Math.min(this.width - LegacyTweaks.width(selected), x));
		y = Math.max(0, Math.min(this.height - LegacyTweaks.height(selected), y));
		LegacyTweaks.Original original = LegacyTweaks.original(selected);
		MenuConfig.Tweak tweak = tweak(selected);
		tweak.dx = x - original.x;
		tweak.dy = y - original.y;
		LegacyTweaks.show(selected, tweak);
	}

	private void toggleHidden() {
		if (selected == null) {
			return;
		}
		MenuConfig.Tweak tweak = tweak(selected);
		tweak.hidden = !tweak.hidden;
		LegacyTweaks.show(selected, tweak);
		MenuConfig.save();
		updateButtons();
	}

	private void rename() {
		if (selected != null) {
			Minecraft.getInstance().openScreen(new LegacyRenameScreen(this, selected, tweak(selected)));
		}
	}

	private void reset() {
		if (selected == null) {
			return;
		}
		MenuConfig.Tweak tweak = tweak(selected);
		tweak.hidden = false;
		tweak.label = null;
		tweak.dx = 0;
		tweak.dy = 0;
		LegacyTweaks.show(selected, tweak);
		MenuConfig.save();
		updateButtons();
	}

	private void close() {
		MenuConfig.save();
		Minecraft.getInstance().openScreen(parent);
	}

	@Override
	public boolean shouldPauseGame() {
		return parent.shouldPauseGame();
	}
}
