package company.jace.menus.mixin;

import org.polyfrost.design.ui.components.TooltipPlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.WrapWithCondition;

import androidx.compose.runtime.Composer;
import androidx.compose.ui.Modifier;
import company.jace.menus.MenuConfig;
import kotlin.jvm.functions.Function0;

/** Leaves out the lobby's Discord button when it's turned off in the editor. */
@Mixin(targets = "org.polyfrost.polyplus.client.gui.lobbyshell.LobbyChromeKt", remap = false)
public abstract class LobbyChromeMixin {
	@WrapWithCondition(method = "ProfileCluster", require = 0, at = @At(value = "INVOKE",
		target = "Lorg/polyfrost/polyplus/client/gui/lobbyshell/LobbyChromeKt;NavIconButton-SlQvamo(Ljava/lang/String;Ljava/lang/String;Lkotlin/jvm/functions/Function0;Landroidx/compose/ui/Modifier;JZLjava/lang/String;Lorg/polyfrost/design/ui/components/TooltipPlacement;FLandroidx/compose/runtime/Composer;II)V"))
	private static boolean jaceMenus$discord(String icon, String description, Function0<?> onClick,
			Modifier modifier, long tint, boolean active, String tooltip, TooltipPlacement placement,
			float frameSize, Composer composer, int changed, int defaults) {
		return !(MenuConfig.get().hideDiscord && icon != null && icon.endsWith("/discord.svg"));
	}
}
