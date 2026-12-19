package company.jace.menus.mixin;

import org.spongepowered.asm.mixin.Mixin;
//#if MC >= 26.1
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import company.jace.menus.Hotbar;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
//#if MC < 26.4
import net.minecraft.client.DeltaTracker;
//#endif
//#if MC >= 26.4
import net.minecraft.client.gui.GuiPipeline;
//#elseif MC >= 26.3
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
//#else
import com.mojang.blaze3d.pipeline.RenderPipeline;
//#endif
//#endif

/**
 * The hotbar, edited: moved (with the hearts, food and experience bar that sit on it) and
 * drawn in OneClient's look. 26.x only; the hotbar moved from Gui to Hud in 26.4.
 */
//#if MC >= 26.4
@Mixin(value = net.minecraft.client.gui.Hud.class, remap = false)
//#elseif MC >= 26.1
@Mixin(value = net.minecraft.client.gui.Gui.class, remap = false)
//#else
@Mixin(net.minecraft.client.Minecraft.class)
//#endif
public abstract class HotbarMixin {
	//#if MC >= 26.4
	@Inject(method = "extractHotbarAndDecorations", at = @At("HEAD"), require = 0)
	private void jaceMenus$move(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		Hotbar.push(graphics);
	}

	@Inject(method = "extractHotbarAndDecorations", at = @At("RETURN"), require = 0)
	private void jaceMenus$moveBack(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		Hotbar.pop(graphics);
	}
	//#elseif MC >= 26.1
	@Inject(method = "extractHotbarAndDecorations", at = @At("HEAD"), require = 0)
	private void jaceMenus$move(GuiGraphicsExtractor graphics, DeltaTracker delta, CallbackInfo ci) {
		Hotbar.push(graphics);
	}

	@Inject(method = "extractHotbarAndDecorations", at = @At("RETURN"), require = 0)
	private void jaceMenus$moveBack(GuiGraphicsExtractor graphics, DeltaTracker delta, CallbackInfo ci) {
		Hotbar.pop(graphics);
	}
	//#endif

	//#if MC >= 26.4
	@WrapOperation(method = "extractItemHotbar", require = 0, at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lnet/minecraft/client/gui/GuiPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
	private void jaceMenus$look(GuiGraphicsExtractor graphics, GuiPipeline pipeline, Identifier sprite,
			int x, int y, int w, int h, Operation<Void> original) {
		if (!Hotbar.draw(graphics, sprite, x, y, w, h)) {
			original.call(graphics, pipeline, sprite, x, y, w, h);
		}
	}
	//#elseif MC >= 26.1
	@WrapOperation(method = "extractItemHotbar", require = 0, at = @At(value = "INVOKE",
		//#if MC >= 26.3
		target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
		//#else
		target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
		//#endif
	private void jaceMenus$look(GuiGraphicsExtractor graphics, RenderPipeline pipeline, Identifier sprite,
			int x, int y, int w, int h, Operation<Void> original) {
		if (!Hotbar.draw(graphics, sprite, x, y, w, h)) {
			original.call(graphics, pipeline, sprite, x, y, w, h);
		}
	}
	//#endif
}
