package company.jace.menus;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * The menu editor: the menu stays where it is, and each of its buttons gets a frame.
 * Click a button to pick it, drag to move it, and use the buttons at the bottom (or H, R,
 * Backspace and the arrow keys) to hide, rename or reset it.
 */
public final class MenuEditorScreen extends Screen {
	private static final int SELECTED = 0xFFFFD54A;
	private static final int FRAME = 0xA0FFFFFF;
	private static final int HIDDEN = 0x80FF5555;

	private final Screen parent;
	private final String screenKey;
	private AbstractWidget selected;
	private boolean dragging;
	private double grabX;
	private double grabY;

	private Button hideButton;
	private Button renameButton;
	private Button resetButton;

	public MenuEditorScreen(Screen parent) {
		super(Component.literal("Edit menu"));
		this.parent = parent;
		this.screenKey = MenuTweaks.screenKey(parent);
	}

	/** The menu's own buttons, without the ones this mod adds. */
	private List<AbstractWidget> targets() {
		List<AbstractWidget> list = new ArrayList<>();
		for (AbstractWidget widget : Screens.getWidgets(parent)) {
			if (!JaceMenus.OWN.contains(widget) && MenuTweaks.original(widget) != null) {
				list.add(widget);
			}
		}
		return list;
	}

	@Override
	protected void init() {
		int y = this.height - 24;
		int x = this.width / 2 - 166;
		hideButton = addRenderableWidget(Button.builder(Component.literal("Hide"), b -> toggleHidden()).bounds(x, y, 80, 20).build());
		renameButton = addRenderableWidget(Button.builder(Component.literal("Rename"), b -> rename()).bounds(x + 84, y, 80, 20).build());
		resetButton = addRenderableWidget(Button.builder(Component.literal("Reset"), b -> reset()).bounds(x + 168, y, 80, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(x + 252, y, 80, 20).build());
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
		hideButton.setMessage(Component.literal(picked && tweak(selected).hidden ? "Show" : "Hide"));
	}

	private MenuConfig.Tweak tweak(AbstractWidget widget) {
		return MenuConfig.get().edit(screenKey, MenuTweaks.original(widget).key());
	}

	private static boolean inside(AbstractWidget widget, double x, double y) {
		return x >= widget.getX() && y >= widget.getY()
			&& x < widget.getX() + widget.getWidth() && y < widget.getY() + widget.getHeight();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		// the menu itself, not reacting to the mouse
		parent.extractRenderState(graphics, -1, -1, delta);

		for (AbstractWidget widget : targets()) {
			boolean hidden = tweak(widget).hidden;
			int x = widget.getX();
			int y = widget.getY();
			int w = widget.getWidth();
			int h = widget.getHeight();
			if (hidden) {
				graphics.fill(x, y, x + w, y + h, 0x60000000);
				graphics.centeredText(this.font, widget.getMessage(), x + w / 2, y + (h - 8) / 2, 0xFF999999);
			}
			int color = widget == selected ? SELECTED : hidden ? HIDDEN : FRAME;
			frame(graphics, x - 1, y - 1, w + 2, h + 2, color);
		}

		graphics.fill(0, 0, this.width, 22, 0xC0000000);
		String help = selected == null
			? "Click a button to change it. Drag to move it."
			: "Drag or use the arrow keys to move it. H hides it, R renames it, Backspace resets it.";
		graphics.centeredText(this.font, Component.literal(help), this.width / 2, 7, 0xFFFFFFFF);
		graphics.fill(0, this.height - 28, this.width, this.height, 0xC0000000);

		super.extractRenderState(graphics, mouseX, mouseY, delta);
	}

	private static void frame(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int color) {
		graphics.fill(x, y, x + w, y + 1, color);
		graphics.fill(x, y + h - 1, x + w, y + h, color);
		graphics.fill(x, y, x + 1, y + h, color);
		graphics.fill(x + w - 1, y, x + w, y + h, color);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent click, boolean doubleClick) {
		if (super.mouseClicked(click, doubleClick)) {
			return true;
		}
		if (click.y() >= this.height - 28 || click.y() < 22) {
			return false;
		}
		List<AbstractWidget> list = targets();
		for (int i = list.size() - 1; i >= 0; i--) {
			AbstractWidget widget = list.get(i);
			if (inside(widget, click.x(), click.y())) {
				selected = widget;
				dragging = true;
				grabX = click.x() - widget.getX();
				grabY = click.y() - widget.getY();
				if (doubleClick) {
					rename();
				}
				updateButtons();
				return true;
			}
		}
		selected = null;
		updateButtons();
		return false;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent drag, double dragX, double dragY) {
		if (dragging && selected != null) {
			moveTo((int) Math.round(drag.x() - grabX), (int) Math.round(drag.y() - grabY));
			return true;
		}
		return super.mouseDragged(drag, dragX, dragY);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent release) {
		if (dragging) {
			dragging = false;
			MenuConfig.save();
		}
		return super.mouseReleased(release);
	}

	@Override
	public boolean keyPressed(KeyEvent key) {
		if (selected != null) {
			int step = this.minecraft.hasShiftDown() ? 10 : 1;
			switch (key.key()) {
				case InputConstants.KEY_H -> { toggleHidden(); return true; }
				case InputConstants.KEY_R -> { rename(); return true; }
				case InputConstants.KEY_BACKSPACE, InputConstants.KEY_DELETE -> { reset(); return true; }
				case InputConstants.KEY_LEFT -> { nudge(-step, 0); return true; }
				case InputConstants.KEY_RIGHT -> { nudge(step, 0); return true; }
				case InputConstants.KEY_UP -> { nudge(0, -step); return true; }
				case InputConstants.KEY_DOWN -> { nudge(0, step); return true; }
				default -> { }
			}
		}
		return super.keyPressed(key);
	}

	private void nudge(int dx, int dy) {
		moveTo(selected.getX() + dx, selected.getY() + dy);
		MenuConfig.save();
	}

	private void moveTo(int x, int y) {
		x = Math.max(0, Math.min(this.width - selected.getWidth(), x));
		y = Math.max(0, Math.min(this.height - selected.getHeight(), y));
		MenuTweaks.Original original = MenuTweaks.original(selected);
		MenuConfig.Tweak tweak = tweak(selected);
		tweak.dx = x - original.x();
		tweak.dy = y - original.y();
		MenuTweaks.show(selected, tweak);
	}

	private void toggleHidden() {
		if (selected == null) {
			return;
		}
		MenuConfig.Tweak tweak = tweak(selected);
		tweak.hidden = !tweak.hidden;
		MenuTweaks.show(selected, tweak);
		MenuConfig.save();
		updateButtons();
	}

	private void rename() {
		if (selected != null) {
			this.minecraft.gui.setScreen(new RenameScreen(this, selected, tweak(selected)));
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
		MenuTweaks.show(selected, tweak);
		MenuConfig.save();
		updateButtons();
	}

	/** Called by the rename screen when it's done. */
	void renamed() {
		MenuConfig.save();
	}

	@Override
	public void onClose() {
		MenuConfig.save();
		this.minecraft.gui.setScreen(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return parent.isPauseScreen();
	}
}
