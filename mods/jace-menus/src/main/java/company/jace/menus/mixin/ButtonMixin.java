package company.jace.menus.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import company.jace.menus.LobbyHooks;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;

/**
 * Minecraft's buttons drawn like the OneClient lobby's: dark see-through rounded panels with a
 * thin light edge, brighter when hovered, faded when off. The label is drawn as usual.
 */
@Mixin(value = AbstractButton.class, remap = false)
public abstract class ButtonMixin {
	@Inject(method = "extractDefaultSprite", at = @At("HEAD"), cancellable = true, require = 0)
	private void jaceMenus$lobbyStyle(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		if (!LobbyHooks.lobbyButtons()) {
			return;
		}
		AbstractButton button = (AbstractButton) (Object) this;
		int x = button.getX(), y = button.getY(), w = button.getWidth(), h = button.getHeight();
		boolean lit = button.active && (button.isHovered() || button.isFocused());
		int fill = !button.active ? 0x60101420 : lit ? 0xD0303A52 : 0xA8141A28;
		int edge = !button.active ? 0x14FFFFFF : lit ? 0x66FFFFFF : 0x24FFFFFF;
		// rounded corners: the corner pixels are left out
		graphics.fill(x + 2, y, x + w - 2, y + h, fill);
		graphics.fill(x, y + 2, x + 2, y + h - 2, fill);
		graphics.fill(x + w - 2, y + 2, x + w, y + h - 2, fill);
		graphics.fill(x + 1, y + 1, x + 2, y + h - 1, fill);
		graphics.fill(x + w - 2, y + 1, x + w - 1, y + h - 1, fill);
		graphics.fill(x + 2, y, x + w - 2, y + 1, edge);
		if (lit) {
			graphics.fill(x + 2, y + h - 1, x + w - 2, y + h, 0x33FFFFFF);
		}
		ci.cancel();
	}
}
