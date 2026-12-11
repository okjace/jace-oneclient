package company.jace.menus.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import company.jace.menus.LobbyHooks;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;

/**
 * Minecraft's buttons drawn like Poly+'s: solid navy with rounded corners, brighter when
 * hovered, faded when off. The label is drawn as usual.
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
		// Poly+'s navy (its settings sidebar), brighter when hovered, faded when off
		int fill = !button.active ? 0x8014192E : lit ? 0xF02A3670 : 0xE61C2347;
		// rounded corners: each of the top and bottom three rows is inset a little
		int[] inset = {3, 1, 1};
		for (int row = 0; row < h; row++) {
			int in = row < inset.length ? inset[row] : h - 1 - row < inset.length ? inset[h - 1 - row] : 0;
			graphics.fill(x + in, y + row, x + w - in, y + row + 1, fill);
		}
		ci.cancel();
	}
}
