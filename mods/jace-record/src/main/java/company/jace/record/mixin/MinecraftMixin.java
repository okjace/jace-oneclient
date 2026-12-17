package company.jace.record.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import company.jace.record.RecorderHook;
import net.minecraft.client.Minecraft;

/** Right after the game has drawn a frame (menus and all), before it goes to the screen. */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Inject(method = "renderFrame", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/GameRenderer;render()V", shift = At.Shift.AFTER))
	private void jaceRecord$afterRender(boolean advanceGameTime, CallbackInfo ci) {
		RecorderHook.afterFrame();
	}
}
