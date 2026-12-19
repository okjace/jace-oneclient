package company.jace.social.mixin;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: it lets JaceSocialMixinPlugin change VoicePaneKt (see there). */
@Mixin(targets = "org.polyfrost.polyplus.client.gui.gamesocial.VoicePaneKt", remap = false)
public abstract class VoicePaneMixin {}
