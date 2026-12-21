package company.jace.discovery.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import company.jace.discovery.Spy;
import net.minecraft.client.multiplayer.ServerList;

/** Tells Spy when servers.dat is loaded (Poly+'s server list does this when it opens). */
@Mixin(value = ServerList.class, remap = false)
public abstract class ServerListMixin {
	@Inject(method = "load", at = @At("HEAD"), require = 0)
	private void jaceDiscovery$load(CallbackInfo ci) {
		Spy.servers("loaded servers.dat");
	}
}
