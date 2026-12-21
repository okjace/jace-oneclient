package company.jace.discovery;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.client.multiplayer.resolver.ResolvedServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerNameResolver;

/**
 * Asks a server how it's doing, the way a server list does (a status ping): players online,
 * its message of the day and how long it took. Each address is asked at most once a minute.
 */
final class Ping {
	/** What a server answered; ok is false when it couldn't be reached. */
	record Status(boolean ok, int online, int max, String motd, long ms) {}

	private record Seen(Status status, long at) {}

	private static final Map<String, Seen> SEEN = new ConcurrentHashMap<>();
	private static final Map<String, Boolean> ASKING = new ConcurrentHashMap<>();
	private static final ExecutorService POOL = Executors.newFixedThreadPool(4, task -> {
		Thread thread = new Thread(task, "Jace Server Discovery ping");
		thread.setDaemon(true);
		return thread;
	});

	private Ping() {}

	/** What's known about this address (null while it's being asked for the first time). */
	static Status get(String address) {
		String key = address.toLowerCase(java.util.Locale.ROOT);
		Seen seen = SEEN.get(key);
		if ((seen == null || System.currentTimeMillis() - seen.at() > 60_000) && ASKING.putIfAbsent(key, true) == null) {
			POOL.execute(() -> {
				try {
					SEEN.put(key, new Seen(ask(address), System.currentTimeMillis()));
				} finally {
					ASKING.remove(key);
				}
			});
		}
		return seen == null ? null : seen.status();
	}

	private static Status ask(String address) {
		try {
			ServerAddress parsed = ServerAddress.parseString(address);
			ResolvedServerAddress resolved = ServerNameResolver.DEFAULT.resolveAddress(parsed).orElse(null);
			if (resolved == null) return new Status(false, 0, 0, "", 0);
			InetSocketAddress to = resolved.asInetSocketAddress();
			long start = System.nanoTime();
			try (Socket socket = new Socket()) {
				socket.connect(to, 5000);
				socket.setSoTimeout(5000);
				DataOutputStream out = new DataOutputStream(socket.getOutputStream());
				DataInputStream in = new DataInputStream(socket.getInputStream());

				// handshake (protocol -1: "just asking"), then the status request
				ByteArrayOutputStream hello = new ByteArrayOutputStream();
				DataOutputStream h = new DataOutputStream(hello);
				varInt(h, 0x00);
				varInt(h, -1);
				string(h, parsed.getHost());
				h.writeShort(parsed.getPort());
				varInt(h, 1);
				varInt(out, hello.size());
				out.write(hello.toByteArray());
				varInt(out, 1);
				varInt(out, 0x00);
				out.flush();

				readVarInt(in); // length
				if (readVarInt(in) != 0x00) return new Status(false, 0, 0, "", 0);
				int size = readVarInt(in);
				if (size < 0 || size > 1 << 21) return new Status(false, 0, 0, "", 0);
				byte[] json = new byte[size];
				in.readFully(json);
				long ms = (System.nanoTime() - start) / 1_000_000;
				JsonObject status = JsonParser.parseString(new String(json, StandardCharsets.UTF_8)).getAsJsonObject();
				int online = 0;
				int max = 0;
				if (status.has("players") && status.get("players").isJsonObject()) {
					JsonObject players = status.getAsJsonObject("players");
					online = players.has("online") ? players.get("online").getAsInt() : 0;
					max = players.has("max") ? players.get("max").getAsInt() : 0;
				}
				String motd = status.has("description") ? flat(status.get("description")) : "";
				motd = motd.replaceAll("§.", "").replaceAll("\\s+", " ").strip();
				return new Status(true, online, max, motd, ms);
			}
		} catch (IOException | RuntimeException e) {
			return new Status(false, 0, 0, "", 0);
		}
	}

	/** A chat component's plain text. */
	private static String flat(JsonElement element) {
		if (element == null || element.isJsonNull()) return "";
		if (element.isJsonPrimitive()) return element.getAsString();
		StringBuilder text = new StringBuilder();
		if (element.isJsonArray()) {
			for (JsonElement part : element.getAsJsonArray()) text.append(flat(part));
			return text.toString();
		}
		JsonObject object = element.getAsJsonObject();
		if (object.has("text")) text.append(flat(object.get("text")));
		if (object.has("extra") && object.get("extra").isJsonArray()) {
			JsonArray extra = object.getAsJsonArray("extra");
			for (JsonElement part : extra) text.append(flat(part));
		}
		return text.toString();
	}

	private static void varInt(DataOutputStream out, int value) throws IOException {
		while ((value & ~0x7F) != 0) {
			out.writeByte((value & 0x7F) | 0x80);
			value >>>= 7;
		}
		out.writeByte(value);
	}

	private static void string(DataOutputStream out, String value) throws IOException {
		byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
		varInt(out, bytes.length);
		out.write(bytes);
	}

	private static int readVarInt(InputStream in) throws IOException {
		int value = 0;
		for (int i = 0; i < 5; i++) {
			int b = in.read();
			if (b < 0) throw new IOException("closed");
			value |= (b & 0x7F) << (7 * i);
			if ((b & 0x80) == 0) return value;
		}
		throw new IOException("VarInt too long");
	}
}
