package company.jace.social.mixin;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: it lets JaceSocialMixinPlugin change CapeResolver (see there). */
@Mixin(targets = "org.polyfrost.polyplus.client.cosmetics.CapeResolver", remap = false)
public abstract class CapeResolverMixin {}
