package company.jace.record.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import company.jace.record.PolyPlusRecordings;

/** Adds Jace Record's recordings to Poly+'s replay sources (its lobby's Replays). Skipped without Poly+. */
@Pseudo
@Mixin(targets = "org.polyfrost.polyplus.compat.replay.ReplayProviders", remap = false)
public class PolyPlusReplaysMixin {
	@Inject(method = "getAll", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
	private void jaceRecord$addRecordings(CallbackInfoReturnable<List<Object>> cir) {
		try {
			cir.setReturnValue(PolyPlusRecordings.with(cir.getReturnValue()));
		} catch (LinkageError | RuntimeException e) {
			// a Poly+ this doesn't fit: its own list, unchanged
		}
	}
}
