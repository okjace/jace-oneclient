package company.jace.social.mixin;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: it lets JaceSocialMixinPlugin change OverviewPaneKt (see there). */
@Mixin(targets = "org.polyfrost.polyplus.client.gui.gamesocial.OverviewPaneKt", remap = false)
public abstract class OverviewPaneMixin {}
