package company.jace.social.mixin;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: it lets JaceSocialMixinPlugin change PartyVoice (see there). */
@Mixin(targets = "org.polyfrost.polyplus.client.party.PartyVoice", remap = false)
public abstract class PartyVoiceMixin {}
