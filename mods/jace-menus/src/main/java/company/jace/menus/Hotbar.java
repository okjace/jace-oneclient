package company.jace.menus;

//#if MC >= 26.1
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
//#endif

/** The hotbar's edits: where it sits and whether it has OneClient's look (26.x). */
public final class Hotbar {
	private Hotbar() {}

	//#if MC >= 26.1
	private static boolean moved;

	static boolean shown() {
		return MenuConfig.get().hotbarX != 0 || MenuConfig.get().hotbarY != 0;
	}

	public static void push(GuiGraphicsExtractor graphics) {
		moved = shown();
		if (moved) {
			graphics.pose().pushMatrix();
			graphics.pose().translate(MenuConfig.get().hotbarX, MenuConfig.get().hotbarY);
		}
	}

	public static void pop(GuiGraphicsExtractor graphics) {
		if (moved) {
			graphics.pose().popMatrix();
			moved = false;
		}
	}

	/** Draws a hotbar part in OneClient's look; false leaves it to Minecraft. */
	public static boolean draw(GuiGraphicsExtractor graphics, Identifier sprite, int x, int y, int w, int h) {
		if (!MenuConfig.get().customLooks || !MenuConfig.get().hotbarLook) {
			return false;
		}
		switch (sprite.getPath()) {
			case "hud/hotbar" -> {
				Look.panel(graphics, x, y, w, h, 0xD810142A);
				Look.frame(graphics, x, y, w, h, 0x30FFFFFF);
				// faint lines between the nine slots
				for (int slot = 1; slot < 9; slot++) {
					int lineX = x + 1 + slot * 20;
					graphics.fill(lineX, y + 4, lineX + 1, y + h - 4, 0x18FFFFFF);
				}
			}
			case "hud/hotbar_selection" -> {
				// the selected slot: a light frame, a little inside the vanilla one
				graphics.fill(x + 2, y + 2, x + w - 2, y + h - 3, 0x307C9CFF);
				Look.frame(graphics, x + 1, y + 1, w - 2, h - 3, Look.ACCENT);
			}
			case "hud/hotbar_offhand_left", "hud/hotbar_offhand_right" -> {
				Look.panel(graphics, x, y + 1, w, h - 1, 0xD810142A);
				Look.frame(graphics, x, y + 1, w, h - 1, 0x30FFFFFF);
			}
			default -> {
				return false;
			}
		}
		return true;
	}
	//#endif
}
