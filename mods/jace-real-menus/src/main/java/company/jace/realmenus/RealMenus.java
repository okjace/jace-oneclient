package company.jace.realmenus;

import java.nio.charset.StandardCharsets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Jace Real Menus: on a server with the Jace Server Mods plugin, the chest windows the server uses
 * as menus (a store, a map picker) open as real menus instead. The server marks which windows are
 * menus on the plugin channel jace:menus, so a real chest, barrel or backpack stays a chest. It's
 * offered by the server through Jace Server Mods and only does anything next to it.
 *
 * jace:menus messages are a byte 1 then a JSON object in UTF-8, with a "type":
 *   game to server: "hello" (protocol, mod): this game shows real menus.
 *   server to game: "menu" (title): the window the server opens next is a menu.
 */
public final class RealMenus implements ClientModInitializer {
	public static final String ID = "jace_real_menus";
	public static final Logger LOG = LoggerFactory.getLogger("Jace Real Menus");
	static final int PROTOCOL = 1;
	/** How long a "menu" note waits for its window, in milliseconds. */
	private static final long WAIT = 1500;

	private static boolean helloSent;
	private static long menuUntil;
	/** The window the player switched back to a chest, so it isn't turned into a menu again. */
	private static int keptAsChest = -1;

	record Raw(byte[] data) implements CustomPacketPayload {
		static final Type<Raw> TYPE = new Type<>(Identifier.fromNamespaceAndPath("jace", "menus"));
		static final StreamCodec<FriendlyByteBuf, Raw> CODEC = StreamCodec.of(
				(buf, raw) -> buf.writeBytes(raw.data()),
				buf -> {
					byte[] bytes = new byte[buf.readableBytes()];
					buf.readBytes(bytes);
					return new Raw(bytes);
				});

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	@Override
	public void onInitializeClient() {
		PayloadTypeRegistry.clientboundPlay().register(Raw.TYPE, Raw.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Raw.TYPE, Raw.CODEC);
		ClientPlayNetworking.registerGlobalReceiver(Raw.TYPE, (payload, context) -> receive(payload.data()));
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(RealMenus::hello));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(RealMenus::reset));
		ClientTickEvents.END_CLIENT_TICK.register(client -> tick());
	}

	/** Real menus only come with Jace Server Mods, which the server offered this mod through. */
	static boolean active() {
		return FabricLoader.getInstance().isModLoaded("jace_server_mods");
	}

	private static void hello() {
		if (helloSent || !active() || !ClientPlayNetworking.canSend(Raw.TYPE)) return;
		helloSent = true;
		JsonObject hello = new JsonObject();
		hello.addProperty("type", "hello");
		hello.addProperty("protocol", PROTOCOL);
		hello.addProperty("mod", FabricLoader.getInstance().getModContainer(ID)
				.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?"));
		byte[] text = hello.toString().getBytes(StandardCharsets.UTF_8);
		byte[] data = new byte[text.length + 1];
		data[0] = 1;
		System.arraycopy(text, 0, data, 1, text.length);
		ClientPlayNetworking.send(new Raw(data));
		LOG.info("Told the server this game shows real menus");
	}

	private static void reset() {
		helloSent = false;
		menuUntil = 0;
		keptAsChest = -1;
	}

	private static void receive(byte[] data) {
		if (data.length < 2 || data[0] != 1 || !active()) return;
		JsonObject json;
		try {
			json = JsonParser.parseString(new String(data, 1, data.length - 1, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (RuntimeException e) {
			return;
		}
		if (json.has("type") && "menu".equals(json.get("type").getAsString())) {
			menuUntil = System.currentTimeMillis() + WAIT;
		}
	}

	private static void tick() {
		if (!helloSent) hello();
		if (menuUntil == 0) return;
		Minecraft mc = Minecraft.getInstance();
		Screen screen = Mc.screen();
		if (mc.player == null || System.currentTimeMillis() > menuUntil) {
			menuUntil = 0;
			return;
		}
		if (screen instanceof AbstractContainerScreen<?> chest && !(screen instanceof MenuScreen)) {
			int id = chest.getMenu().containerId;
			// 0 is the player's own inventory
			if (id == 0 || id == keptAsChest) return;
			menuUntil = 0;
			keptAsChest = -1;
			Mc.setScreen(new MenuScreen(chest));
		}
	}

	/** The player chose to see this window as the chest it is. */
	static void keepAsChest(AbstractContainerScreen<?> chest) {
		keptAsChest = chest.getMenu().containerId;
		Mc.setScreen(chest);
	}
}
