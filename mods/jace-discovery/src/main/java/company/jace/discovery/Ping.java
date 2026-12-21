package company.jace.discovery;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.resolver.ResolvedServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerNameResolver;

/**
 * Asks a server how it's doing, the way a server list does (a status ping): players online,
 * its message of the day and how long it took. Each address is asked at most once a minute.
 */
final class Ping {
	/**
	 * What a server answered; ok is false when it couldn't be reached. motd is its message's first
	 * line with Minecraft's colour codes (§), icon its picture (a PNG, or null).
	 */
	record Status(boolean ok, int online, int max, String motd, long ms, byte[] icon) {}

	private static final Status DOWN = new Status(false, 0, 0, "", 0, null);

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
			if (resolved == null) return DOWN;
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
				if (readVarInt(in) != 0x00) return DOWN;
				int size = readVarInt(in);
				if (size < 0 || size > 1 << 21) return DOWN;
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
				String motd = status.has("description") ? legacy(status.get("description"), "") : "";
				motd = firstLine(motd);
				byte[] icon = null;
				if (status.has("favicon") && status.get("favicon").isJsonPrimitive()) {
					String data = status.get("favicon").getAsString();
					int comma = data.indexOf(',');
					try {
						if (data.startsWith("data:image/png;base64,") && comma > 0) {
							icon = Base64.getMimeDecoder().decode(data.substring(comma + 1));
						}
					} catch (IllegalArgumentException e) {
						icon = null;
					}
				}
				return new Status(true, online, max, motd, ms, icon);
			}
		} catch (IOException | RuntimeException e) {
			return DOWN;
		}
	}

	private static final String[] COLOURS = {"black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple",
		"gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white"};
	private static final int[] RGB = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
		0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};

	/** A server message (text, or chat-component JSON) as text with Minecraft's § colour codes. */
	static String legacy(JsonElement element, String style) {
		if (element == null || element.isJsonNull()) return "";
		if (element.isJsonPrimitive()) return style + element.getAsString();
		StringBuilder text = new StringBuilder();
		if (element.isJsonArray()) {
			for (JsonElement part : element.getAsJsonArray()) text.append(legacy(part, style));
			return text.toString();
		}
		JsonObject object = element.getAsJsonObject();
		String mine = style;
		if (object.has("color") && object.get("color").isJsonPrimitive()) {
			String code = colourCode(object.get("color").getAsString());
			if (code != null) mine = "§" + code + bolds(style);
		}
		if (object.has("bold") && object.get("bold").isJsonPrimitive()) {
			boolean bold = object.get("bold").getAsBoolean();
			if (bold && !mine.contains("§l")) mine = mine + "§l";
			if (!bold && mine.contains("§l")) mine = "§r" + mine.replace("§l", "");
		}
		if (object.has("text")) text.append("§r").append(mine).append(object.get("text").getAsString());
		if (object.has("extra") && object.get("extra").isJsonArray()) {
			JsonArray extra = object.getAsJsonArray("extra");
			for (JsonElement part : extra) text.append(legacy(part, mine));
		}
		return text.toString();
	}

	private static String bolds(String style) {
		return style.contains("§l") ? "§l" : "";
	}

	/** §-code of a colour name or #rrggbb (the nearest of Minecraft's 16). */
	private static String colourCode(String colour) {
		for (int i = 0; i < COLOURS.length; i++) if (COLOURS[i].equals(colour)) return Integer.toHexString(i);
		if (colour.startsWith("#") && colour.length() == 7) {
			try {
				int rgb = Integer.parseInt(colour.substring(1), 16);
				int best = 15;
				long bestD = Long.MAX_VALUE;
				for (int i = 0; i < RGB.length; i++) {
					long dr = ((rgb >> 16) & 255) - ((RGB[i] >> 16) & 255);
					long dg = ((rgb >> 8) & 255) - ((RGB[i] >> 8) & 255);
					long db = (rgb & 255) - (RGB[i] & 255);
					long d = dr * dr + dg * dg + db * db;
					if (d < bestD) {
						bestD = d;
						best = i;
					}
				}
				return Integer.toHexString(best);
			} catch (NumberFormatException e) {
				return null;
			}
		}
		return null;
	}

	/** The first line with words in it, without the spaces some servers centre it with. */
	private static String firstLine(String motd) {
		for (String line : motd.split("\n")) {
			String bare = line.replaceAll("§.", "").strip();
			if (!bare.isEmpty()) {
				// drop the spaces before the first letter, keeping the codes
				StringBuilder out = new StringBuilder();
				boolean started = false;
				for (int i = 0; i < line.length(); i++) {
					char c = line.charAt(i);
					if (c == '§' && i + 1 < line.length()) {
						out.append(c).append(line.charAt(++i));
					} else if (started || !Character.isWhitespace(c)) {
						started = true;
						out.append(c);
					}
				}
				return out.toString().replaceAll("\\s{2,}", " ").stripTrailing();
			}
		}
		return "";
	}

	/** A message with § codes cut to a width (Minecraft's letters). */
	static String clipLegacy(Font font, String text, int width) {
		if (font.width(text) <= width) return text;
		return font.plainSubstrByWidth(text, Math.max(0, width - font.width("…"))) + "§r§7…";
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
