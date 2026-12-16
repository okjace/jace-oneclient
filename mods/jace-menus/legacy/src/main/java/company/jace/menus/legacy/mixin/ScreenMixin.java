package company.jace.menus.legacy.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import company.jace.menus.legacy.LegacyTweaks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;

/** Puts the saved changes on a menu's buttons when it opens, and handles Edit menu. */
@Mixin(Screen.class)
public abstract class ScreenMixin {
	@Inject(method = "init(Lnet/minecraft/client/Minecraft;II)V", at = @At("TAIL"))
	private void jaceMenus$opened(Minecraft client, int width, int height, CallbackInfo ci) {
		LegacyTweaks.opened((Screen) (Object) this);
	}

	@Inject(method = "buttonClicked", at = @At("HEAD"), cancellable = true)
	private void jaceMenus$clicked(ButtonWidget button, CallbackInfo ci) {
		if (LegacyTweaks.clicked((Screen) (Object) this, button)) {
			ci.cancel();
		}
	}
}
