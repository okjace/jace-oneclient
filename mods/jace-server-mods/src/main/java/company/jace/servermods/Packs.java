package company.jace.servermods;

import java.net.URL;
import java.util.List;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.server.DownloadedPackSource;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;

/**
 * Where mixin.PackPushMixin hands over a resource pack Minecraft was about to ask about. Answering
 * does what Minecraft's own question does (allow or reject server packs, then pass the pack on),
 * except it doesn't change the server's "Server Resource Packs" setting in the server list.
 */
public final class Packs implements Session.PackAnswer {
	private final Minecraft minecraft;
	private final Connection connection;

	private Packs(Minecraft minecraft, Connection connection) {
		this.minecraft = minecraft;
		this.connection = connection;
	}

	/** True when Jace Server Mods asks about it, so Minecraft shouldn't. */
	public static boolean pushed(Minecraft minecraft, Connection connection, UUID id, URL url, String hash,
			boolean required, Component prompt) {
		try {
			return Session.packPushed(new Session.PackAsk(id, url, hash, required, prompt, new Packs(minecraft, connection)));
		} catch (RuntimeException e) {
			JaceServerMods.LOG.warn("Couldn't ask about the server's resource pack; Minecraft asks instead", e);
			return false;
		}
	}

	@Override
	public void accept(List<Session.PackAsk> packs) {
		DownloadedPackSource source = minecraft.getDownloadedPackSource();
		source.allowServerPacks();
		for (Session.PackAsk p : packs) source.pushPack(p.id(), p.url(), p.hash());
	}

	@Override
	public void decline(List<Session.PackAsk> packs, boolean disconnect) {
		DownloadedPackSource source = minecraft.getDownloadedPackSource();
		source.rejectServerPacks();
		if (disconnect) connection.disconnect(Component.translatable("multiplayer.requiredTexturePrompt.disconnect"));
		for (Session.PackAsk p : packs) source.pushPack(p.id(), p.url(), p.hash());
	}
}
