package company.jace.menus.mixin;

import java.util.ArrayList;
import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import company.jace.menus.MenuConfig;
import company.jace.menus.PolyPlusMenus;

/** Adds Edit menu to the lobby's mod buttons, next to Mod Menu and Screenshots. */
@Mixin(targets = "org.polyfrost.polyplus.client.gui.ModIntegrationButtons", remap = false)
public abstract class ModIntegrationButtonsMixin {
	@Inject(method = "available", at = @At("RETURN"), cancellable = true, require = 0)
	private void jaceMenus$addEditButton(CallbackInfoReturnable<List<Object>> cir) {
		if (!MenuConfig.get().showEditButton) {
			return;
		}
		Object button = PolyPlusMenus.barButton();
		if (button != null) {
			List<Object> buttons = new ArrayList<>(cir.getReturnValue());
			buttons.add(button);
			cir.setReturnValue(buttons);
		}
	}
}
