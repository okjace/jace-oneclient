package company.jace.social.mixin;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: it lets JaceSocialMixinPlugin change FriendsRepository (see there). */
@Mixin(targets = "org.polyfrost.polyplus.client.social.FriendsRepository", remap = false)
public abstract class FriendsRepositoryMixin {}
