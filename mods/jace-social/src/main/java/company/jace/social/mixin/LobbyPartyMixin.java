package company.jace.social.mixin;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: it lets JaceSocialMixinPlugin change LobbyPartyKt (see there). */
@Mixin(targets = "org.polyfrost.polyplus.client.gui.lobbyshell.LobbyPartyKt", remap = false)
public abstract class LobbyPartyMixin {}
