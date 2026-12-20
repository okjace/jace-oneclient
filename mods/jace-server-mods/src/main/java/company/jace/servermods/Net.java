package company.jace.servermods;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The plugin channel, jace:mods. Every message is raw bytes: the first byte says what it is.
 * 1: a JSON object in UTF-8 (the rest of the message), with a "type":
 *    game to server: "hello" (protocol, minecraft: the game's version, mod, hotwire), sent once the
 *      server registers the channel; "get" (id): send me that mod's jar; "status" (id, result):
 *      how it went, for the server's log.
 *    server to game: "offer" (server: its name, mods: [{id, name, description, version, file,
 *      size, sha256, url?}], pack?: {description, required}); "error" (id, message).
 * 2: a piece of a mod's jar: id (Java modified UTF-8, as DataOutput.writeUTF), offset (long),
 *    total size (long), then the bytes.
 * The server plugin (server-plugin/ in this folder) speaks the same.
 */
final class Net {
	private Net() {}

	static final byte JSON = 1;
	static final byte CHUNK = 2;
	static final int PROTOCOL = 1;

	record Raw(byte[] data) implements CustomPacketPayload {
		static final Type<Raw> TYPE = new Type<>(Identifier.fromNamespaceAndPath("jace", "mods"));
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

	record Chunk(String id, long offset, long total, byte[] bytes) {}

	static void register() {
		PayloadTypeRegistry.clientboundPlay().register(Raw.TYPE, Raw.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Raw.TYPE, Raw.CODEC);
	}

	static boolean canSend() {
		return ClientPlayNetworking.canSend(Raw.TYPE);
	}

	static void send(JsonObject message) {
		byte[] text = message.toString().getBytes(StandardCharsets.UTF_8);
		byte[] data = new byte[text.length + 1];
		data[0] = JSON;
		System.arraycopy(text, 0, data, 1, text.length);
		ClientPlayNetworking.send(new Raw(data));
	}

	/** The JSON in a message, or null when it's something else. */
	static JsonObject json(byte[] data) {
		if (data.length < 2 || data[0] != JSON) return null;
		try {
			return JsonParser.parseString(new String(data, 1, data.length - 1, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (RuntimeException e) {
			JaceServerMods.LOG.warn("The server sent jace:mods something that isn't JSON: {}", e.toString());
			return null;
		}
	}

	/** The jar piece in a message, or null when it's something else. */
	static Chunk chunk(byte[] data) {
		if (data.length < 1 || data[0] != CHUNK) return null;
		try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data, 1, data.length - 1))) {
			String id = in.readUTF();
			long offset = in.readLong();
			long total = in.readLong();
			return new Chunk(id, offset, total, in.readAllBytes());
		} catch (IOException e) {
			return null;
		}
	}
}
