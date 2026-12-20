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
 * Asks the launcher who is online (every 10 seconds) and about the call (every 2). A chat whose
 * last message changed, from someone else, makes a pop-up. What it last heard is kept through
 * a missed answer or two, so nothing on screen blinks.
 */
final class Social {
	private Social() {}

	/** One person in a call or voice room. */
	record Person(String name, boolean muted, boolean deafened, boolean me) {}

	/** The call as the launcher last told it (state: idle, calling, ringing, in-call). */
	record Call(String state, String peer, boolean muted, String room, boolean connecting, List<Person> people) {
		static final Call NONE = new Call("idle", "", false, null, false, List.of());

		boolean active() {
			return room != null || !"idle".equals(state);
		}
	}

	/** Jace Social answered last time: signed in and on in Jace OneClient. Nothing shows without it. */
	static volatile boolean signedIn;
	/** Online friends' names, sorted. */
	static volatile List<String> online = List.of();
	/** Jace Social's names for players (uuid -> name), for the party list. */
	static volatile Map<String, String> names = Map.of();
	static volatile Call call = Call.NONE;
	/** When this call started (for its timer), 0 when not in one. */
	static volatile long callSince;

	private static Map<String, String> lastSeen;
	private static long nextSocial;
	private static int socialFailures, callFailures;

	static void start() {
		if (!Link.available()) return;
		ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "Jace Social HUD");
			t.setDaemon(true);
			return t;
		});
		timer.scheduleWithFixedDelay(Social::tick, 1, 2, TimeUnit.SECONDS);
	}

	private static void tick() {
		boolean panels = Settings.enabled && (Settings.friendsOn || Settings.partyOn || Settings.callOn);
		if (!panels && !Settings.popups) return;
		if (Settings.enabled && Settings.callOn && signedIn) askCall();
		long now = System.currentTimeMillis();
		if (now >= nextSocial) {
			nextSocial = now + (signedIn ? 10_000 : 4_000);
			askSocial();
		}
	}

	private static void askCall() {
		try {
			readCall(Link.get("/call"));
			callFailures = 0;
		} catch (Exception e) {
			if (++callFailures >= 3) setCall(Call.NONE);
		}
	}

	private static void askSocial() {
		try {
			readSocial(Link.get("/social"));
			socialFailures = 0;
			signedIn = true;
		} catch (Exception e) {
			// not signed in, Jace Social off, or the launcher gone: after a few misses, nothing is shown
			if (++socialFailures >= 3) {
				signedIn = false;
				online = List.of();
				setCall(Call.NONE);
			}
		}
	}

	private static void readCall(JsonObject json) {
		JsonObject voice = Link.obj(json, "voice");
		List<Person> people = new ArrayList<>();
		if (voice != null && voice.has("participants") && voice.get("participants").isJsonArray()) {
			for (JsonElement e : voice.getAsJsonArray("participants")) {
				if (!e.isJsonObject()) continue;
				JsonObject p = e.getAsJsonObject();
				String name = Link.str(p, "name");
				people.add(new Person(name.isEmpty() ? "Someone" : name, Link.bool(p, "muted"), Link.bool(p, "deafened"), Link.bool(p, "me")));
			}
		}
		String room = voice == null ? null : Link.str(voice, "channel_name");
		if (room != null && room.isEmpty()) room = "Voice";
		boolean muted = voice != null ? Link.bool(voice, "muted") : Link.bool(json, "muted");
		String peer = Link.str(json, "peer_name");
		setCall(new Call(Link.str(json, "state").isEmpty() ? "idle" : Link.str(json, "state"), peer, muted, room,
			voice != null && Link.bool(voice, "connecting"), List.copyOf(people)));
	}

	private static void setCall(Call next) {
		boolean talking = "in-call".equals(next.state()) || (next.room() != null && !next.connecting());
		if (!talking) callSince = 0;
		else if (callSince == 0) callSince = System.currentTimeMillis();
		call = next;
	}

	private static void readSocial(JsonObject json) {
		String self = Link.str(json, "self");
		JsonObject namesJson = Link.obj(json, "names");
		Map<String, String> known = new HashMap<>();
		if (namesJson != null) {
			for (var entry : namesJson.entrySet()) {
				if (entry.getValue().isJsonPrimitive()) known.put(entry.getKey(), entry.getValue().getAsString());
			}
		}

		List<String> on = new ArrayList<>();
		if (json.has("friends") && json.get("friends").isJsonArray()) {
			for (JsonElement e : json.getAsJsonArray("friends")) {
				if (!e.isJsonObject()) continue;
				JsonObject f = e.getAsJsonObject();
				String name = Link.str(f, "name");
				if (!name.isEmpty()) known.put(Link.str(f, "uuid"), name);
				if (Link.bool(f, "online")) on.add(name.isEmpty() ? "Someone" : name);
			}
		}
		on.sort(String.CASE_INSENSITIVE_ORDER);
		online = List.copyOf(on);
		names = Map.copyOf(known);

		Map<String, String> seen = new HashMap<>();
		List<String[]> fresh = new ArrayList<>();
		if (json.has("chats") && json.get("chats").isJsonArray()) {
			for (JsonElement e : json.getAsJsonArray("chats")) {
				if (!e.isJsonObject()) continue;
				JsonObject chat = e.getAsJsonObject();
				String id = Link.str(chat, "id");
				JsonObject last = Link.obj(chat, "last");
				if (last == null) continue;
				String at = Link.str(last, "sent_at");
				seen.put(id, at);
				String sender = Link.str(last, "sender");
				boolean direct = Link.bool(chat, "direct");
				if (lastSeen == null || at.equals(lastSeen.get(id)) || sender.equals(self)) continue;
				if (!direct && !Settings.groupPopups) continue;
				String who = known.getOrDefault(sender, "Someone");
				String group = Link.str(chat, "name");
				String title = direct ? who : who + " in " + (group.isEmpty() ? "a group" : group);
				fresh.add(new String[] {title, Link.str(last, "content")});
			}
		}
		lastSeen = seen;
		if (!fresh.isEmpty() && Settings.popups) {
			Minecraft.getInstance().execute(() -> {
				// a burst (back from being away) is one pop-up, not a pile
				if (fresh.size() > 2) Popups.show(fresh.size() + " new messages", "From " + fresh.get(0)[0] + " and others");
				else for (String[] p : fresh) Popups.show(p[0], p[1]);
			});
		}
	}
}
