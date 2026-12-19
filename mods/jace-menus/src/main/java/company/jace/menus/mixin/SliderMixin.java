package company.jace.menus.mixin;

import org.spongepowered.asm.mixin.Mixin;
//#if MC >= 26.1
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import company.jace.menus.LobbyHooks;
import company.jace.menus.Look;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
//#endif
import net.minecraft.client.gui.components.AbstractSliderButton;

/** Minecraft's sliders drawn like OneClient's: a navy track with a light handle (26.x). */
//#if MC >= 26.1
@Mixin(value = AbstractSliderButton.class, remap = false)
//#else
@Mixin(AbstractSliderButton.class)
//#endif
public abstract class SliderMixin {
	//#if MC >= 26.1
	@Shadow protected double value;

	//#if MC >= 26.4
	@Inject(method = "extractWidgetRenderState", at = @At("HEAD"), cancellable = true, require = 0)
	private void jaceMenus$look(GuiGraphicsExtractor graphics, CallbackInfo ci) {
	//#else
	@Inject(method = "extractWidgetRenderState", at = @At("HEAD"), cancellable = true, require = 0)
	private void jaceMenus$look(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
	//#endif
		if (!LobbyHooks.styledButtons()) {
			return;
		}
		AbstractSliderButton slider = (AbstractSliderButton) (Object) this;
		int x = slider.getX(), y = slider.getY(), w = slider.getWidth(), h = slider.getHeight();
		boolean lit = slider.active && (slider.isHovered() || slider.isFocused());
		Look.panel(graphics, x, y, w, h, !slider.active ? Look.NAVY_OFF : Look.NAVY);
		// the filled part, then the handle
		int handle = x + (int) (value * (w - 8));
		graphics.fill(x + 3, y + h - 4, handle + 4, y + h - 2, lit ? 0xC07C9CFF : 0x907C9CFF);
		Look.panel(graphics, handle, y, 8, h, lit ? 0xFFFFFFFF : 0xFFC9D2F0);
		graphics.centeredText(Minecraft.getInstance().font, slider.getMessage(), x + w / 2, y + (h - 8) / 2,
			slider.active ? 0xFFFFFFFF : 0xFFA0A0A0);
		ci.cancel();
	}
	//#endif
}
