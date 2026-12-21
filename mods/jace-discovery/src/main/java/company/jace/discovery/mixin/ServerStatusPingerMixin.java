package company.jace.discovery.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import company.jace.discovery.Spy;
import net.minecraft.client.multiplayer.ServerStatusPinger;

/** Tells Spy when servers are pinged, and when the pinger is ticked (only while a list is open). */
@Mixin(value = ServerStatusPinger.class, remap = false)
public abstract class ServerStatusPingerMixin {
	@Inject(method = "pingServer", at = @At("HEAD"), require = 0)
	private void jaceDiscovery$ping(CallbackInfo ci) {
		Spy.servers("pinged a server");
	}

	@Inject(method = "tick", at = @At("HEAD"), require = 0)
	private void jaceDiscovery$tick(CallbackInfo ci) {
		Spy.tick();
	}
}
