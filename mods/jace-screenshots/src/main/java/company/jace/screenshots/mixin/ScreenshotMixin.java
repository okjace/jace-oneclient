package company.jace.screenshots.mixin;

import java.io.File;
import java.util.function.Consumer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.mojang.blaze3d.pipeline.RenderTarget;

import company.jace.screenshots.Shots;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.Component;

/**
 * Notices each screenshot the game saves: where it goes (the name the game picks, or the one
 * it was given), then, once it's written, tells Shots.
 */
@Mixin(Screenshot.class)
abstract class ScreenshotMixin {
	@Inject(method = "grab(Ljava/io/File;Ljava/lang/String;Lcom/mojang/blaze3d/pipeline/RenderTarget;ILjava/util/function/Consumer;)V", at = @At("HEAD"))
	private static void jaceScreenshots$start(File gameDir, String name, RenderTarget target, int downscale, Consumer<Component> done, CallbackInfo ci) {
		Shots.starting(gameDir, name);
	}

	@ModifyVariable(method = "grab(Ljava/io/File;Ljava/lang/String;Lcom/mojang/blaze3d/pipeline/RenderTarget;ILjava/util/function/Consumer;)V", at = @At("HEAD"), argsOnly = true)
	private static Consumer<Component> jaceScreenshots$whenSaved(Consumer<Component> done) {
		return message -> {
			done.accept(message);
			Shots.saved();
		};
	}

	@Inject(method = "getFile", at = @At("RETURN"))
	private static void jaceScreenshots$file(File dir, CallbackInfoReturnable<File> cir) {
		Shots.named(cir.getReturnValue());
	}
}
