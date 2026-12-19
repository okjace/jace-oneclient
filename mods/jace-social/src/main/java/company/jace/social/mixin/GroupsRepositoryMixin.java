package company.jace.social.mixin;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: it lets JaceSocialMixinPlugin change GroupsRepository (see there). */
@Mixin(targets = "org.polyfrost.polyplus.client.social.GroupsRepository", remap = false)
public abstract class GroupsRepositoryMixin {}
