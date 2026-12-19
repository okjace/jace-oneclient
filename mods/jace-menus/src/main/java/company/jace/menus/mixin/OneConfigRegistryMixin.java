package company.jace.menus.mixin;

import org.spongepowered.asm.mixin.Mixin;

/**
 * Empty on purpose: it lets JaceMenusMixinPlugin reach OneConfig's page list, so OneClient's
 * own Main Menu page is left out (its options are on Jace Menus' page).
 */
@Mixin(targets = "org.polyfrost.oneconfig.internal.ui.api.ConfigRegistry", remap = false)
public abstract class OneConfigRegistryMixin {}
