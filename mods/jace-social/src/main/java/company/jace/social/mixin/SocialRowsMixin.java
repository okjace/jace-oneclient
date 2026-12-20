package company.jace.social.mixin;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: it lets JaceSocialMixinPlugin change SocialRowsKt (see there). */
@Mixin(targets = "org.polyfrost.polyplus.client.gui.lobbysocial.SocialRowsKt", remap = false)
public abstract class SocialRowsMixin {}
