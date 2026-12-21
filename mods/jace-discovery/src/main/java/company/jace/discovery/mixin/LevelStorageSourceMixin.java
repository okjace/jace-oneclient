package company.jace.discovery.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import company.jace.discovery.Spy;
import net.minecraft.world.level.storage.LevelStorageSource;

/** Tells Spy when the worlds list is read (Poly+'s Singleplayer page: the server list was left). */
@Mixin(value = LevelStorageSource.class, remap = false)
public abstract class LevelStorageSourceMixin {
	@Inject(method = "findLevelCandidates", at = @At("HEAD"), require = 0)
	private void jaceDiscovery$worlds(CallbackInfoReturnable<?> cir) {
		Spy.worlds();
	}
}
