package company.jace.discovery.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.gui.font.FontTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

//#if MC >= 26.4
import net.minecraft.resources.Identifier;
//#else
import java.util.function.Supplier;
//#endif

/**
 * Smooth letters for Server Discovery's own fonts (jace_discovery:body, bold, title). Minecraft
 * samples every font texture pixel-for-pixel (nearest), which suits its blocky font but makes a
 * smooth font jagged: its letters sit between screen pixels. Only this mod's fonts are
 * sampled smoothly (linear), and only their smooth (grayscale) letters, not the blocky fallback
 * letters they borrow from Minecraft's font; Minecraft's font and other mods' stay as they were.
 */
@Mixin(FontTexture.class)
public abstract class FontTextureMixin {
	//#if MC >= 26.4
	@ModifyArg(method = "<init>", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/systems/SamplerCache;getRepeat(Lcom/mojang/renderpearl/api/textures/FilterMode;)Lcom/mojang/renderpearl/api/textures/GpuSampler;"))
	private FilterMode jaceDiscovery$smooth(FilterMode mode, @Local(argsOnly = true) Identifier id,
			@Local(argsOnly = true) boolean colored) {
		return !colored && id != null && id.toString().contains("jace_discovery") ? FilterMode.LINEAR : mode;
	}
	//#else
	@ModifyArg(method = "<init>", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/systems/SamplerCache;getRepeat(Lcom/mojang/renderpearl/api/textures/FilterMode;)Lcom/mojang/renderpearl/api/textures/GpuSampler;"))
	private FilterMode jaceDiscovery$smooth(FilterMode mode, @Local(argsOnly = true) Supplier<String> name,
			@Local(argsOnly = true) boolean colored) {
		if (colored) return mode;
		String label = name == null ? null : name.get();
		return label != null && label.contains("jace_discovery") ? FilterMode.LINEAR : mode;
	}
	//#endif
}
