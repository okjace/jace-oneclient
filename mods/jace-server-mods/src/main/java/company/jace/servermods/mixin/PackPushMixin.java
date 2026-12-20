package company.jace.servermods.mixin;

import java.net.URL;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import company.jace.servermods.Packs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;

/**
 * When a server sends a resource pack and Minecraft would ask about it (the server's "Server
 * Resource Packs" is Prompt, or the pack is required and it's Disabled), Jace Server Mods asks on
 * its own screen instead, next to the server's mods. When the player already chose Enabled or
 * Disabled in the server list, Minecraft carries on as usual.
 */
@Mixin(value = ClientCommonPacketListenerImpl.class, remap = false)
public abstract class PackPushMixin {
	@Shadow
	@Final
	protected Minecraft minecraft;

	@Shadow
	@Final
	protected Connection connection;

	@Shadow
	@Final
	protected ServerData serverData;

	@Shadow
	private static URL parseResourcePackUrl(String url) {
		throw new AssertionError();
	}

	@Inject(method = "handleResourcePackPush", cancellable = true, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
			target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V"))
	private void jaceServerMods$ask(ClientboundResourcePackPushPacket packet, CallbackInfo ci) {
		ServerData.ServerPackStatus status = serverData != null ? serverData.getResourcePackStatus() : ServerData.ServerPackStatus.PROMPT;
		boolean minecraftWouldAsk = status == ServerData.ServerPackStatus.PROMPT
				|| (packet.required() && status == ServerData.ServerPackStatus.DISABLED);
		if (!minecraftWouldAsk) return;
		URL url = parseResourcePackUrl(packet.url());
		if (url == null) return; // Minecraft tells the server the link is bad
		if (Packs.pushed(minecraft, connection, packet.id(), url, packet.hash(), packet.required(), packet.prompt().orElse(null))) {
			ci.cancel();
		}
	}
}
