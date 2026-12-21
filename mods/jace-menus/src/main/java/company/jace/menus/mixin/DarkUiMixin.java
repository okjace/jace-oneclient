package company.jace.menus.mixin;

import org.spongepowered.asm.mixin.Mixin;
//#if MC >= 26.1
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.llamalad7.mixinextras.sugar.Local;

import company.jace.menus.Look;
import company.jace.menus.Mc;
import company.jace.menus.MenuConfig;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.resources.Identifier;
//#endif

/**
 * The dark inventory: chests, the inventory, furnaces and every other container are drawn in
 * OneClient's navy instead of Minecraft's light grey, with light label text. Their pictures are
 * multiplied by a navy colour as they're drawn, so it works with any container and resource
 * pack, and items on top are untouched. 26.x only.
 */
//#if MC >= 26.1
@Mixin(value = net.minecraft.client.gui.GuiGraphicsExtractor.class, remap = false)
//#else
@Mixin(net.minecraft.client.Minecraft.class)
//#endif
public abstract class DarkUiMixin {
	//#if MC >= 26.1
	//#if MC >= 26.4
	private static final String PIPE = "Lnet/minecraft/client/gui/GuiPipeline;";
	//#elseif MC >= 26.3
	private static final String PIPE = "Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;";
	//#else
	private static final String PIPE = "Lcom/mojang/blaze3d/pipeline/RenderPipeline;";
	//#endif
	private static final String ID = "Lnet/minecraft/resources/Identifier;";

	/** A whole container picture (textures/gui/container/...png, the recipe book). */
	@ModifyVariable(method = "innerBlit(" + PIPE + ID + "IIIIFFFFI)V", at = @At("HEAD"), argsOnly = true, ordinal = 4, require = 0)
	private int jaceMenus$darkTexture(int color, @Local(argsOnly = true) Identifier texture) {
		String path = texture.getPath();
		return dark() && (path.startsWith("textures/gui/container/") || path.equals("textures/gui/recipe_book.png"))
			? Look.dark(color) : color;
	}

	/** A container sprite (slots, tabs, arrows, the creative inventory's scroll bar). */
	@ModifyVariable(method = "blitSprite(" + PIPE + ID + "IIIII)V", at = @At("HEAD"), argsOnly = true, ordinal = 4, require = 0)
	private int jaceMenus$darkSprite(int color, @Local(argsOnly = true) Identifier sprite) {
		return darkSprite(sprite) ? Look.dark(color) : color;
	}

	/** Part of a container sprite (progress arrows, fuel flames). */
	@ModifyVariable(method = "blitSprite(" + PIPE + ID + "IIIIIIIII)V", at = @At("HEAD"), argsOnly = true, ordinal = 8, require = 0)
	private int jaceMenus$darkSpritePart(int color, @Local(argsOnly = true) Identifier sprite) {
		return darkSprite(sprite) ? Look.dark(color) : color;
	}

	/** Container labels ("Inventory", "Chest"): Minecraft's dark grey becomes light, to read on navy. */
	@ModifyVariable(method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V",
		at = @At("HEAD"), argsOnly = true, ordinal = 2, require = 0)
	private int jaceMenus$lightLabel(int color) {
		return color == 0xFF404040 && dark() && Mc.screen() instanceof AbstractContainerScreen<?> ? Look.LABEL : color;
	}

	private static boolean darkSprite(Identifier sprite) {
		String path = sprite.getPath();
		return dark() && (path.startsWith("container/") || path.startsWith("recipe_book/"))
			// the hovered-slot highlight stays light so it shows on navy
			&& !path.startsWith("container/slot_highlight");
	}

	private static boolean dark() {
		return MenuConfig.get().customLooks && MenuConfig.get().darkInventory && !packLayout();
	}

	private static net.minecraft.client.gui.screens.Screen lastScreen;
	private static net.minecraft.network.chat.Component lastTitle;
	private static boolean lastLayout;

	/**
	 * A server menu laid out by its resource pack: the pack draws its own panels and buttons from
	 * the window's title (in the pack's own font characters, U+E000 to U+F8FF), matched to the
	 * chest picture as Minecraft draws it. Turning that chest navy would leave the pack's pieces
	 * light on dark, so these windows keep Minecraft's look.
	 */
	private static boolean packLayout() {
		if (!(Mc.screen() instanceof AbstractContainerScreen<?> screen)) return false;
		net.minecraft.network.chat.Component title = screen.getTitle();
		if (screen != lastScreen || title != lastTitle) {
			lastScreen = screen;
			lastTitle = title;
			lastLayout = title.getString().chars().anyMatch(c -> c >= 0xE000 && c <= 0xF8FF);
		}
		return lastLayout;
	}
	//#endif
}
