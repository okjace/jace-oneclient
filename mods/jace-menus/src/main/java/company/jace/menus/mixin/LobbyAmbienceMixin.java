package company.jace.menus.mixin;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: it lets JaceMenusMixinPlugin reach the lobby music's screen check. */
@Mixin(targets = "org.polyfrost.polyplus.client.lobby.LobbyAmbience", remap = false)
public abstract class LobbyAmbienceMixin {}
