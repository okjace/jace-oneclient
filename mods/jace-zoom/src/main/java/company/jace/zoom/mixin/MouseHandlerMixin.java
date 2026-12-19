package company.jace.zoom.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import company.jace.zoom.Mc;
import company.jace.zoom.Zoom;
import net.minecraft.client.MouseHandler;

/** Scrolling while zoomed zooms (instead of changing the hotbar slot); turning is slower. */
@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
	@Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
	private void jaceZoom$scroll(long window, double x, double y, CallbackInfo ci) {
		if (Mc.screen() == null && Zoom.scroll(y)) {
			ci.cancel();
		}
	}

	/** The mouse sensitivity, the first number turnPlayer reads. */
	@ModifyExpressionValue(method = "turnPlayer", at = @At(value = "INVOKE", target = "Ljava/lang/Double;doubleValue()D", ordinal = 0))
	private double jaceZoom$slower(double sensitivity) {
		double factor = Zoom.mouseFactor();
		// Minecraft cubes (sensitivity * 0.6 + 0.2), so scale that part, not the slider
		if (factor == 1.0) return sensitivity;
		double turn = (sensitivity * 0.6 + 0.2) * Math.cbrt(factor);
		return (turn - 0.2) / 0.6;
	}
}
