package company.jace.social.mixin;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: it lets JaceSocialMixinPlugin change SocialPartsKt (see there). */
@Mixin(targets = "org.polyfrost.polyplus.client.gui.lobbysocial.SocialPartsKt", remap = false)
public abstract class SocialPartsMixin {}
