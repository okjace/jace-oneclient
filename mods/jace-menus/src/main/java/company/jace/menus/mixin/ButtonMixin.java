package company.jace.menus.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import company.jace.menus.LobbyHooks;
//#if MC < 26.1
import net.minecraft.client.Minecraft;
//#endif
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;

/**
 * Minecraft's buttons drawn like OneClient's: solid navy with rounded corners, brighter when
 * hovered, faded when off; in every menu, in a world too. On 26.x only the background is swapped and the label is drawn as
 * usual; before that a button is drawn in one go, so the label is drawn here too.
 */
//#if MC >= 26.1
@Mixin(value = AbstractButton.class, remap = false)
//#else
@Mixin(AbstractButton.class)
//#endif
public abstract class ButtonMixin {
	//#if MC >= 26.1
	@Inject(method = "extractDefaultSprite", at = @At("HEAD"), cancellable = true, require = 0)
	private void jaceMenus$lobbyStyle(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		if (LobbyHooks.styledButtons()) {
			background(graphics);
			ci.cancel();
		}
	}
	//#else
	@Inject(method = "renderWidget", at = @At("HEAD"), cancellable = true, require = 0)
	private void jaceMenus$lobbyStyle(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
		if (LobbyHooks.styledButtons()) {
			AbstractButton button = (AbstractButton) (Object) this;
			background(graphics);
			graphics.centeredText(Minecraft.getInstance().font, button.getMessage(),
				button.getX() + button.getWidth() / 2, button.getY() + (button.getHeight() - 8) / 2,
				button.active ? 0xFFFFFFFF : 0xFFA0A0A0);
			ci.cancel();
		}
	}
	//#endif

	private void background(GuiGraphicsExtractor graphics) {
		AbstractButton button = (AbstractButton) (Object) this;
		boolean lit = button.active && (button.isHovered() || button.isFocused());
		company.jace.menus.Look.panel(graphics, button.getX(), button.getY(), button.getWidth(), button.getHeight(),
			!button.active ? company.jace.menus.Look.NAVY_OFF : lit ? company.jace.menus.Look.NAVY_LIT : company.jace.menus.Look.NAVY);
	}
}
