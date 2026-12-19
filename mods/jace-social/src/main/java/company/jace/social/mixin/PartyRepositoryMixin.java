package company.jace.social.mixin;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: it lets JaceSocialMixinPlugin change PartyRepository (see there). */
@Mixin(targets = "org.polyfrost.polyplus.client.party.PartyRepository", remap = false)
public abstract class PartyRepositoryMixin {}
