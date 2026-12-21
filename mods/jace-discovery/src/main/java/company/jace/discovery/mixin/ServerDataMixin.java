package company.jace.discovery.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import company.jace.discovery.Spy;
import net.minecraft.client.multiplayer.ServerData;

/** Tells Spy when a server entry is made. */
@Mixin(value = ServerData.class, remap = false)
public abstract class ServerDataMixin {
	@Inject(method = "<init>", at = @At("TAIL"), require = 0)
	private void jaceDiscovery$made(CallbackInfo ci) {
		Spy.servers("made a server");
	}
}
