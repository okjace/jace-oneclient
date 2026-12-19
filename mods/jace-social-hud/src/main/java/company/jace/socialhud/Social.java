package company.jace.socialhud;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import net.minecraft.client.Minecraft;

/**
 * Asks the launcher every few seconds who is online and what each chat's last message is.
 * A chat whose last message changed, from someone else, makes a pop-up.
 */
final class Social {
	private Social() {}

	/** Online friends' names, sorted (read on the game's thread). */
	static volatile List<String> online = List.of();
	static volatile int friends;
	/** Why the list is empty, if Jace Social didn't answer (null when it did). */
	static volatile String problem;

	/** Each chat's last message time, so a new one is noticed (null before the first answer). */
	private static Map<String, String> lastSeen;
	private static long nextAsk;

	static void start() {
		if (!Link.available()) return;
		ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "Jace Social HUD");
			t.setDaemon(true);
			return t;
		});
		timer.scheduleWithFixedDelay(Social::maybeAsk, 2, 1, TimeUnit.SECONDS);
	}

	private static void maybeAsk() {
		long now = System.currentTimeMillis();
		if (now < nextAsk || (!Settings.showList && !Settings.popups)) return;
		nextAsk = now + (long) (Math.max(5f, Settings.every) * 1000);
		try {
			read(Link.get("/social"));
			problem = null;
		} catch (Exception e) {
			problem = e.getMessage();
		}
	}

	private static void read(JsonObject json) {
		String self = Link.str(json, "self");
		JsonObject names = json.has("names") && json.get("names").isJsonObject() ? json.getAsJsonObject("names") : new JsonObject();

		List<String> on = new ArrayList<>();
		int count = 0;
		if (json.has("friends") && json.get("friends").isJsonArray()) {
			for (JsonElement e : json.getAsJsonArray("friends")) {
				if (!e.isJsonObject()) continue;
				JsonObject f = e.getAsJsonObject();
				count++;
				if (f.has("online") && !f.get("online").isJsonNull() && f.get("online").getAsBoolean()) {
					String name = Link.str(f, "name");
					on.add(name.isEmpty() ? "Someone" : name);
				}
			}
		}
		on.sort(String.CASE_INSENSITIVE_ORDER);
		online = List.copyOf(on);
		friends = count;

		Map<String, String> seen = new HashMap<>();
		List<String[]> fresh = new ArrayList<>();
		if (json.has("chats") && json.get("chats").isJsonArray()) {
			for (JsonElement e : json.getAsJsonArray("chats")) {
				if (!e.isJsonObject()) continue;
				JsonObject chat = e.getAsJsonObject();
				String id = Link.str(chat, "id");
				JsonObject last = chat.has("last") && chat.get("last").isJsonObject() ? chat.getAsJsonObject("last") : null;
				if (last == null) continue;
				String at = Link.str(last, "sent_at");
				seen.put(id, at);
				String sender = Link.str(last, "sender");
				boolean direct = chat.has("direct") && !chat.get("direct").isJsonNull() && chat.get("direct").getAsBoolean();
				if (lastSeen == null || at.equals(lastSeen.get(id)) || sender.equals(self)) continue;
				if (!direct && !Settings.groupPopups) continue;
				String who = Link.str(names, sender);
				if (who.isEmpty()) who = "Someone";
				String title = direct ? who : who + " in " + (Link.str(chat, "name").isEmpty() ? "a group" : Link.str(chat, "name"));
				fresh.add(new String[] {title, Link.str(last, "content")});
			}
		}
		lastSeen = seen;
		if (!fresh.isEmpty() && Settings.popups) {
			Minecraft.getInstance().execute(() -> {
				for (String[] p : fresh) Popups.show(p[0], p[1]);
			});
		}
	}
}
