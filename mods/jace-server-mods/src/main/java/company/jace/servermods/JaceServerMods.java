package company.jace.servermods;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mojang.brigadier.context.CommandContext;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.C2SPlayChannelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.network.chat.Component;

/**
 * Jace Server Mods: a server with the Jace Server Mods plugin can offer mods for this game. The
 * player sees each one (name, what the server says it does, its size) under a warning to only
 * install mods from people they know, and chooses Install or Don't install; nothing goes in
 * without that click. The server's resource pack is asked about on the same screen. Installs go
 * through Hotwire when it's there, and a restart is offered when Hotwire says one is needed.
 */
public final class JaceServerMods implements ClientModInitializer {
	public static final String ID = "jace_server_mods";
	public static final Logger LOG = LoggerFactory.getLogger("Jace Server Mods");

	@Override
	public void onInitializeClient() {
		Net.register();
		ClientPlayNetworking.registerGlobalReceiver(Net.Raw.TYPE, (payload, context) -> Session.receive(payload.data()));
		// The server says it speaks jace:mods (Bukkit tells the game which channels it listens on)
		C2SPlayChannelEvents.REGISTER.register((handler, sender, client, channels) -> {
			if (channels.contains(Net.Raw.TYPE.id())) client.execute(Session::hello);
		});
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(Session::hello));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(Session::reset));
		ClientTickEvents.END_CLIENT_TICK.register(client -> Session.tick());
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> dispatcher.register(
				ClientCommands.literal("servermods")
					.executes(JaceServerMods::show)
					.then(ClientCommands.literal("forget").executes(JaceServerMods::forget))));
	}

	private static int show(CommandContext<FabricClientCommandSource> c) {
		if (!Session.showAll()) {
			c.getSource().sendFeedback(say("This server doesn't offer any mods."));
		}
		return 1;
	}

	private static int forget(CommandContext<FabricClientCommandSource> c) {
		String server = Session.serverKey();
		boolean had = Choices.forget(server);
		c.getSource().sendFeedback(say(had
				? "Forgot your choices for this server. Its mods are asked about again when you next join."
				: "There were no choices to forget for this server."));
		return 1;
	}

	static Component say(String text) {
		return Component.literal("Jace Server Mods  ").withColor(Look.ACCENT & 0xFFFFFF)
				.append(Component.literal(text).withColor(Look.MUTED & 0xFFFFFF));
	}
}
