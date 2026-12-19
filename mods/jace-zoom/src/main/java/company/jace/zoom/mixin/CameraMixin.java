package company.jace.zoom.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import company.jace.zoom.Zoom;
import net.minecraft.client.Camera;

/** Narrows the field of view by the zoom (the hand and the HUD keep theirs). */
@Mixin(Camera.class)
abstract class CameraMixin {
	@Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
	private void jaceZoom$zoom(float partialTick, CallbackInfoReturnable<Float> cir) {
		float zoom = Zoom.frame();
		if (zoom != 1f) {
			cir.setReturnValue(cir.getReturnValueF() / zoom);
		}
	}
}
