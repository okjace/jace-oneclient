package company.jace.servermenus;

import java.nio.charset.StandardCharsets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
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
 * This version talks on jace:real_menus_3. 1.0 used jace:menus and 1.1.0 used jace:real_menus,
 * and either can still be in the game this session: on its own channel, an older one hears
 * nothing from a server that knows this one is here.
 * Messages are a byte 1 then a JSON object in UTF-8, with a "type":
 *   game to server: "hello" (protocol, mod): this game shows real menus.
 *   server to game: "window" (title): the window the server opens next is a menu.
 *   game to server: "ask" (id): is the window open now a menu? (Protocol 2. For windows the
 *     server didn't say about first, like one a plugin reopened to change its title.)
 *   server to game: "window" (id) or "chest" (id): the answer.
 * A window that was a menu stays one when the server opens it again under the same number, as
 * plugins do to change a menu's title or background.
 */
public final class RealMenus implements ClientModInitializer {
	public static final String ID = "jace_real_menus_3";
	/**
	 * The earlier Jace Real Menus this one takes over from: 1.0, and 1.1.0, whose code had the
	 * same names as OneClient's Jace Menus and could crash the game next to it.
	 */
	private static final String[] EARLIER = {"jace_real_menus", "jace_real_menus_2"};
	public static final Logger LOG = LoggerFactory.getLogger("Jace Real Menus");
	static final int PROTOCOL = 2;
	/** How long a "menu" note waits for its window, in milliseconds. */
	private static final long WAIT = 1500;

	private static boolean helloSent;
	private static long menuUntil;
	/** The window the player switched back to a chest, so it isn't turned into a menu again. */
	private static int keptAsChest = -1;
	/** The window shown as a real menu last, while it stays open. */
	private static int menuWindow = -1;
	/** The window the server said is a menu, when the game asked. */
	private static int answeredMenu = -1;
	/** The chest screen the game asked the server about, so it asks once. */
	private static Screen asked;

	record Raw(byte[] data) implements CustomPacketPayload {
		static final Type<Raw> TYPE = new Type<>(Identifier.fromNamespaceAndPath("jace", "real_menus_3"));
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
		// set the earlier versions aside only when the game closes: their jars are still being read while the game starts
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			for (String id : EARLIER) retire(id);
		});
	}

	/**
	 * The earlier versions had other mod ids, so they can still be in the game next to this one.
	 * Their jars are set aside (renamed, not deleted) when the game closes, so they don't load at
	 * the next start; until then the server talks to this one only, so the old ones do nothing.
	 */
	private static void retire(String id) {
		FabricLoader.getInstance().getModContainer(id).ifPresent(old -> {
			java.util.List<java.nio.file.Path> paths;
			try {
				paths = old.getOrigin().getPaths();
			} catch (RuntimeException e) {
				return; // not a jar of its own
			}
			for (java.nio.file.Path jar : new java.util.LinkedHashSet<>(paths)) {
				if (!jar.getFileName().toString().endsWith(".jar") || !java.nio.file.Files.isRegularFile(jar)) continue;
				java.nio.file.Path aside = jar.resolveSibling(jar.getFileName() + ".replaced");
				try {
					java.nio.file.Files.move(jar, aside, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
					LOG.info("Set {} aside ({}): this version replaces it", old.getMetadata().getName() + " " + old.getMetadata().getVersion(), aside.getFileName());
				} catch (java.io.IOException | RuntimeException e) {
					LOG.warn("Couldn't set {} aside ({}); remove {} from the mods folder", id, e.toString(), jar);
				}
			}
		});
	}

	/** Real menus only come with Jace Server Mods, which the server offered this mod through. */
	static boolean active() {
		return FabricLoader.getInstance().isModLoaded("jace_server_mods");
	}

	private static void send(JsonObject json) {
		byte[] text = json.toString().getBytes(StandardCharsets.UTF_8);
		byte[] data = new byte[text.length + 1];
		data[0] = 1;
		System.arraycopy(text, 0, data, 1, text.length);
		ClientPlayNetworking.send(new Raw(data));
	}

	private static void hello() {
		if (helloSent || !active() || !ClientPlayNetworking.canSend(Raw.TYPE)) return;
		helloSent = true;
		JsonObject hello = new JsonObject();
		hello.addProperty("type", "hello");
		hello.addProperty("protocol", PROTOCOL);
		hello.addProperty("mod", FabricLoader.getInstance().getModContainer(ID)
				.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?"));
		send(hello);
		LOG.info("Told the server this game shows real menus");
	}

	private static void reset() {
		helloSent = false;
		menuUntil = 0;
		keptAsChest = -1;
		menuWindow = -1;
		answeredMenu = -1;
		asked = null;
	}

	private static void receive(byte[] data) {
		if (data.length < 2 || data[0] != 1 || !active()) return;
		JsonObject json;
		try {
			json = JsonParser.parseString(new String(data, 1, data.length - 1, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (RuntimeException e) {
			return;
		}
		String type = json.has("type") ? json.get("type").getAsString() : "";
		if ("window".equals(type)) {
			if (json.has("id")) answeredMenu = json.get("id").getAsInt();
			else menuUntil = System.currentTimeMillis() + WAIT;
		}
	}

	private static void tick() {
		if (!helloSent) hello();
		Minecraft mc = Minecraft.getInstance();
		Screen screen = Mc.screen();
		if (menuUntil != 0 && System.currentTimeMillis() > menuUntil) menuUntil = 0;
		if (mc.player == null || !helloSent) return;
		if (screen instanceof MenuScreen menu) {
			menuWindow = menu.window();
			return;
		}
		if (!(screen instanceof AbstractContainerScreen<?> chest)) {
			// closed, or some other screen: the windows start over
			menuWindow = -1;
			keptAsChest = -1;
			answeredMenu = -1;
			asked = null;
			return;
		}
		int id = chest.getMenu().containerId;
		// 0 is the player's own inventory
		if (id == 0 || id == keptAsChest) return;
		if (menuUntil != 0 || id == menuWindow || id == answeredMenu) {
			menuUntil = 0;
			answeredMenu = -1;
			keptAsChest = -1;
			MenuScreen menu = new MenuScreen(chest);
			Mc.setScreen(menu);
			menu.describe();
			return;
		}
		// a window the server didn't say about: ask, once
		if (asked != chest && ClientPlayNetworking.canSend(Raw.TYPE)) {
			asked = chest;
			JsonObject ask = new JsonObject();
			ask.addProperty("type", "ask");
			ask.addProperty("id", id);
			send(ask);
		}
	}

	/** The player chose to see this window as the chest it is. */
	static void keepAsChest(AbstractContainerScreen<?> chest) {
		keptAsChest = chest.getMenu().containerId;
		Mc.setScreen(chest);
	}
}
