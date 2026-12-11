package company.jace.menus.mixin;

import org.spongepowered.asm.mixin.Mixin;

/**
 * Empty on purpose: it lets JaceMenusMixinPlugin reach the lobby's top row (LobbyChromeKt),
 * whose button method has a Kotlin name (NavIconButton-SlQvamo) Mixin's injectors can't target.
 */
@Mixin(targets = "org.polyfrost.polyplus.client.gui.lobbyshell.LobbyChromeKt", remap = false)
public abstract class LobbyChromeMixin {}
