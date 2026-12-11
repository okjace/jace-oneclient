package company.jace.menus.mixin;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: it lets JaceMenusMixinPlugin reach the lobby scene's screen check. */
@Mixin(targets = "org.polyfrost.polyplus.client.lobby.LobbyScene", remap = false)
public abstract class LobbySceneMixin {}
