package company.jace.social;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Jace Social's friends and chats inside Poly+'s, the way Jace OneClient shows them: friends on
 * both appear once, Jace Social's chats come first and keep the numbers the launcher gave them
 * (from 1,900,000,000, so they never clash with Poly+'s), and anything about one of them goes
 * to the launcher, which sends it to Jace Social. Poly+'s own lists are left as they are:
 * the screens read copies with Jace Social's added (see Hooks.friends and Hooks.groups).
 */
final class JaceChats {
	/** Jace OneClient numbers Jace Social's chats from here (jace.rs in the app) */
	static final int FIRST_ID = 1_900_000_000;
	private static final long REFRESH_MS = 15_000;
	private static final long OPEN_CHAT_MS = 3_000;

	private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> {
		Thread thread = new Thread(r, "Jace Social");
		thread.setDaemon(true);
		return thread;
	});

	record Friend(String uuid, String name, boolean online, String since) {}
	record Chat(int id, boolean direct, String name, List<String> members, String peer, JsonObject last, boolean unread) {}
	record Roster(String self, List<Friend> friends, List<Chat> chats) {
		static final Roster EMPTY = new Roster("", List.of(), List.of());
	}

	private static volatile Roster roster = Roster.EMPTY;
	private static volatile long rosterVersion;

	/** Poly+'s flow and the merged copy the screens get, per list */
	private static final Map<Object, Merged> MERGED = new ConcurrentHashMap<>();
	private static final Map<Integer, Object> MESSAGES = new ConcurrentHashMap<>();
	private static final Set<Integer> OPEN = ConcurrentHashMap.newKeySet();
	/** Polyfrost's own friends, as last seen: someone only on Jace Social is called there */
	private static volatile List<?> polyFriends = List.of();

	private JaceChats() {}

	static boolean isJace(int id) {
		return id >= FIRST_ID;
	}

	static String norm(String id) {
		return id == null ? "" : id.replace("-", "").toLowerCase(Locale.ROOT);
	}

	static boolean samePlayer(String a, String b) {
		return norm(a).equals(norm(b));
	}

	// -- the lists

	private static final class Merged {
		final Object base;
		final Object out;
		final boolean friends;
		Object lastBase;
		long lastVersion = -1;

		Merged(Object base, boolean friends) {
			this.base = base;
			this.friends = friends;
			this.out = Kt.mutableStateFlow(Kt.value(base));
		}

		void update() {
			Object now = Kt.value(base);
			long version = rosterVersion;
			if (now == lastBase && version == lastVersion) {
				return;
			}
			lastBase = now;
			lastVersion = version;
			List<?> list = now instanceof List<?> l ? l : List.of();
			if (friends) {
				polyFriends = list;
			}
			Kt.setValue(out, friends ? mergeFriends(list) : mergeChats(list));
		}
	}

	static Object friends(Object polyFlow) {
		return merged(polyFlow, true);
	}

	static Object chats(Object polyFlow) {
		return merged(polyFlow, false);
	}

	private static Object merged(Object polyFlow, boolean friends) {
		if (!Link.available()) {
			return polyFlow;
		}
		Merged merged = MERGED.computeIfAbsent(polyFlow, base -> new Merged(base, friends));
		merged.update();
		return merged.out;
	}

	/** Keeps the merged lists current (Poly+ changes its own at any time) */
	static void tick() {
		for (Merged merged : MERGED.values()) {
			try {
				merged.update();
			} catch (RuntimeException e) {
				JaceSocial.LOG.debug("[Jace Social] list update: {}", e.toString());
			}
		}
	}

	private static List<Object> mergeFriends(List<?> poly) {
		List<Object> out = new ArrayList<>(poly);
		for (Friend friend : roster.friends()) {
			boolean there = false;
			for (Object existing : poly) {
				if (samePlayer(Poly.friendPlayer(existing), friend.uuid())) {
					there = true;
					break;
				}
			}
			if (!there) {
				out.add(Poly.friend(friend.uuid(), friend.online(), friend.since()));
			}
		}
		return out;
	}

	private static List<Object> mergeChats(List<?> poly) {
		List<Object> out = new ArrayList<>();
		for (Chat chat : roster.chats()) {
			Object last = null;
			if (chat.last() != null) {
				last = Poly.lastMessage(Link.str(chat.last(), "content"), Link.str(chat.last(), "sender"),
					Link.str(chat.last(), "sent_at"));
			}
			out.add(Poly.group(chat.id(), chat.direct(), chat.direct() ? null : chat.name(), chat.members(), last, chat.unread()));
		}
		out.addAll(poly);
		return out;
	}

	/** A Jace Social friend (whether or not also a Poly+ friend): calls to them ring on Jace Social. */
	static boolean isJaceFriend(String player) {
		return player != null && Link.available() && problem.isEmpty()
			&& roster.friends().stream().anyMatch(f -> samePlayer(f.uuid(), player));
	}

	/** Jace Social friends' names (uuid -> name). */
	static java.util.Map<String, String> jaceFriendNames() {
		java.util.Map<String, String> names = new java.util.HashMap<>();
		for (Friend friend : roster.friends()) {
			if (friend.name() != null && !friend.name().isEmpty()) {
				names.put(norm(friend.uuid()), friend.name());
			}
		}
		return names;
	}

	static boolean isJaceOnlyFriend(String player) {
		if (player == null || !Link.available()) {
			return false;
		}
		boolean jace = roster.friends().stream().anyMatch(f -> samePlayer(f.uuid(), player));
		if (!jace) {
			return false;
		}
		for (Object friend : polyFriends) {
			if (samePlayer(Poly.friendPlayer(friend), player)) {
				return false;
			}
		}
		return true;
	}

	// -- reading from the launcher

	/** Friends and chats, every 15 seconds (and after anything changes them) */
	/** Why there's no Jace Social right now, in words for the player ("" when it works). JaceSocial shows it once. */
	static volatile String problem = "";

	/** The launcher's answer, said so the player knows what to do. */
	static String explain(String message) {
		if (message.contains("is off")) {
			return "Jace Social is off. In Jace OneClient, turn on Settings > Launcher > Use Jace Social to get your "
				+ "Jace Social friends, chats and calls here";
		}
		return "Jace Social: " + message;
	}

	static void refresh() {
		if (!Link.available()) {
			return;
		}
		try {
			JsonObject social = Link.get("/social");
			problem = "";
			String self = Link.str(social, "self");
			List<Friend> friends = new ArrayList<>();
			Map<String, String> names = new HashMap<>();
			for (JsonElement element : array(social, "friends")) {
				JsonObject f = element.getAsJsonObject();
				Friend friend = new Friend(Link.str(f, "uuid"), Link.str(f, "name"), Link.bool(f, "online"), Link.str(f, "since"));
				friends.add(friend);
				names.put(friend.uuid(), friend.name());
			}
			List<Chat> chats = new ArrayList<>();
			for (JsonElement element : array(social, "chats")) {
				JsonObject c = element.getAsJsonObject();
				List<String> members = new ArrayList<>();
				for (JsonElement member : array(c, "members")) {
					members.add(member.getAsString());
				}
				JsonObject last = c.has("last") && c.get("last").isJsonObject() ? c.getAsJsonObject("last") : null;
				chats.add(new Chat(c.get("id").getAsInt(), Link.bool(c, "direct"), Link.str(c, "name"), members,
					Link.str(c, "peer"), last, Link.bool(c, "unread")));
			}
			if (social.has("names") && social.get("names").isJsonObject()) {
				for (var entry : social.getAsJsonObject("names").entrySet()) {
					names.put(entry.getKey(), entry.getValue().getAsString());
				}
			}
			Poly.addNames(names);
			Roster next = new Roster(self, Collections.unmodifiableList(friends), Collections.unmodifiableList(chats));
			if (!next.equals(roster)) {
				roster = next;
				rosterVersion++;
			}
		} catch (Link.LinkException e) {
			// Jace Social off in the launcher, or the launcher closed: no Jace Social lists
			if (!roster.equals(Roster.EMPTY)) {
				roster = Roster.EMPTY;
				rosterVersion++;
			}
			String why = explain(e.getMessage());
			if (!why.equals(problem)) {
				JaceSocial.LOG.info("[Jace Social] no friends or chats: {}", e.getMessage());
			}
			problem = why;
		} catch (RuntimeException e) {
			JaceSocial.LOG.warn("[Jace Social] couldn't read friends and chats: {}", e.toString());
		}
	}

	private static JsonArray array(JsonObject json, String key) {
		JsonElement value = json.get(key);
		return value != null && value.isJsonArray() ? value.getAsJsonArray() : new JsonArray();
	}

	static long refreshEvery() {
		return REFRESH_MS;
	}

	static long openChatEvery() {
		return OPEN_CHAT_MS;
	}

	/** Messages of the chats on screen, every few seconds (Jace Social has no websocket here) */
	static void refreshOpenChats() {
		for (int id : OPEN) {
			loadMessages(id, null);
		}
	}

	private static Object messages(int id) {
		return MESSAGES.computeIfAbsent(id, key -> {
			Object flow = Kt.mutableStateFlow(List.of());
			WORK.execute(() -> loadMessages(key, null));
			return flow;
		});
	}

	@SuppressWarnings("unchecked")
	private static List<Object> current(int id) {
		Object value = Kt.value(messages(id));
		return value instanceof List<?> l ? (List<Object>) l : List.of();
	}

	/** Newest messages (before == null), or the page before that message */
	private static void loadMessages(int id, Long before) {
		try {
			String path = "/social/messages?chat=" + id + (before == null ? "" : "&before=" + before);
			JsonObject page = Link.get(path);
			Map<Long, Object> byId = new java.util.TreeMap<>();
			for (Object message : current(id)) {
				byId.put((Long) Kt.call(message, "getId"), message);
			}
			if (before == null) {
				// the newest page replaces the newest part (edits and deletions show)
				long oldestNew = Long.MAX_VALUE;
				List<Object> fresh = new ArrayList<>();
				for (JsonElement element : array(page, "messages")) {
					Object message = message(element.getAsJsonObject());
					long messageId = (Long) Kt.call(message, "getId");
					oldestNew = Math.min(oldestNew, messageId);
					fresh.add(message);
				}
				final long cut = oldestNew;
				byId.keySet().removeIf(key -> key >= cut);
				for (Object message : fresh) {
					byId.put((Long) Kt.call(message, "getId"), message);
				}
			} else {
				for (JsonElement element : array(page, "messages")) {
					Object message = message(element.getAsJsonObject());
					byId.put((Long) Kt.call(message, "getId"), message);
				}
			}
			List<Object> next = new ArrayList<>(byId.values());
			if (!next.equals(current(id))) {
				Kt.setValue(messages(id), next);
			}
		} catch (Link.LinkException e) {
			JaceSocial.LOG.debug("[Jace Social] messages: {}", e.getMessage());
		} catch (RuntimeException e) {
			JaceSocial.LOG.warn("[Jace Social] couldn't read messages: {}", e.toString());
		}
	}

	private static Object message(JsonObject m) {
		String edited = Link.str(m, "edited_at");
		return Poly.message(m.get("id").getAsLong(), Link.str(m, "sender"), Link.str(m, "content"),
			Link.str(m, "sent_at"), edited.isEmpty() ? null : edited);
	}

	// -- GroupsRepository, for Jace Social's chats

	static Object groups(String method, Object[] args) {
		if (method.equals("openDirectMessage")) {
			return openDirectMessage((String) args[0], args[1]);
		}
		int id = (Integer) args[0];
		if (method.equals("sendMessage") && args[1] instanceof String text && command(id, text.trim())) {
			return Kt.doneJob();
		}
		if (!isJace(id) || !Link.available()) {
			return Hooks.PASS;
		}
		switch (method) {
			case "messagesFlow":
				return messages(id);
			case "loadMessages": {
				Long before = (Long) args[1];
				WORK.execute(() -> loadMessages(id, before));
				return Kt.doneJob();
			}
			case "sendMessage": {
				String text = (String) args[1];
				WORK.execute(() -> {
					JsonObject body = new JsonObject();
					body.addProperty("chat", id);
					body.addProperty("content", text);
					post("/social/send", body);
					loadMessages(id, null);
					refresh();
				});
				return Kt.doneJob();
			}
			case "editMessage": {
				long messageId = (Long) args[1];
				String text = (String) args[2];
				WORK.execute(() -> {
					JsonObject body = new JsonObject();
					body.addProperty("chat", id);
					body.addProperty("id", messageId);
					body.addProperty("content", text);
					post("/social/edit", body);
					loadMessages(id, null);
				});
				return Kt.doneJob();
			}
			case "deleteMessage": {
				long messageId = (Long) args[1];
				WORK.execute(() -> {
					JsonObject body = new JsonObject();
					body.addProperty("chat", id);
					body.addProperty("id", messageId);
					post("/social/delete", body);
					List<Object> left = new ArrayList<>(current(id));
					left.removeIf(m -> Objects.equals(Kt.call(m, "getId"), messageId));
					Kt.setValue(messages(id), left);
				});
				return Kt.doneJob();
			}
			case "markRead": {
				long messageId = (Long) args[1];
				Object done = args[2];
				WORK.execute(() -> {
					JsonObject body = new JsonObject();
					body.addProperty("chat", id);
					body.addProperty("id", messageId);
					boolean ok = post("/social/read", body);
					if (done != null) {
						Kt.call(done, "invoke", (Object) ok);
					}
				});
				return null;
			}
			case "conversationShown":
			case "readingStarted":
				OPEN.add(id);
				return null;
			case "conversationHidden":
			case "readingStopped":
				OPEN.remove(id);
				return null;
			case "acknowledge":
				return null;
			case "addMember":
			case "removeMember": {
				String player = (String) args[1];
				boolean add = method.equals("addMember");
				WORK.execute(() -> {
					JsonObject body = new JsonObject();
					body.addProperty("chat", id);
					body.addProperty("uuid", player);
					body.addProperty("add", add);
					post("/social/members", body);
					refresh();
				});
				return Kt.doneJob();
			}
			case "claimSpecialChatGroup":
				return Kt.doneJob();
			case "newestMessage": {
				List<Object> list = current(id);
				return list.isEmpty() ? null : list.get(list.size() - 1);
			}
			default:
				return Hooks.PASS;
		}
	}

	/** A direct message with someone who is only a Jace Social friend opens on Jace Social. */
	private static Object openDirectMessage(String player, Object done) {
		if (!isJaceOnlyFriend(player)) {
			return Hooks.PASS;
		}
		WORK.execute(() -> {
			try {
				JsonObject body = new JsonObject();
				body.addProperty("uuid", player);
				JsonObject chat = Link.post("/social/dm", body).getAsJsonObject("chat");
				refresh();
				int id = chat.get("id").getAsInt();
				List<String> members = new ArrayList<>();
				for (JsonElement member : array(chat, "members")) {
					members.add(member.getAsString());
				}
				Object summary = Poly.group(id, true, null, members, null, false);
				if (done != null) {
					Kt.call(done, "invoke", Kt.success(summary));
				}
			} catch (Link.LinkException | RuntimeException e) {
				if (done != null) {
					Kt.call(done, "invoke", Kt.failure(new IllegalStateException(e.getMessage())));
				}
			}
		});
		return Kt.doneJob();
	}

	private static boolean post(String path, JsonObject body) {
		try {
			Link.post(path, body);
			return true;
		} catch (Link.LinkException e) {
			Poly.notice(e.getMessage(), null, null, null, null);
			return false;
		}
	}

	// -- calls

	/**
	 * Chat commands, in any chat: /call starts a call with that chat (a Jace Social call through
	 * the launcher, or a Poly+ party call), /hangup ends it, /mute mutes you.
	 */
	private static boolean command(int id, String text) {
		String command = text.toLowerCase(Locale.ROOT);
		switch (command) {
			case "/call", "/voice" -> {
				if (isJace(id) && Link.available()) {
					WORK.execute(() -> {
						JsonObject body = new JsonObject();
						body.addProperty("chat", id);
						if (post("/social/call", body)) {
							Poly.notice("Calling through Jace OneClient...", null, null, null, null);
						}
					});
				} else {
					List<String> members = polyMembers(id);
					if (members.isEmpty()) {
						return false;
					}
					PartyCall.callPolyChat(members);
				}
				return true;
			}
			case "/hangup", "/leave" -> {
				if (Poly.inVoice()) {
					Kt.call(Poly.voice(), "leave");
				}
				if (Link.available()) {
					WORK.execute(() -> {
						post("/call/hangup", null);
						post("/voice/leave", null);
					});
				}
				return true;
			}
			case "/mute" -> {
				if (Poly.inVoice()) {
					Kt.call(Poly.voice(), "toggleMute");
				} else if (Link.available()) {
					WORK.execute(() -> {
						post("/call/mute", null);
						post("/voice/mute", null);
					});
				}
				return true;
			}
			default -> {
				return false;
			}
		}
	}

	/** The members of a Poly+ chat, from Poly+'s own chat list */
	private static List<String> polyMembers(int id) {
		try {
			Object repo = Kt.instance("org.polyfrost.polyplus.client.social.GroupsRepository");
			Object groups = Kt.value(Kt.call(Kt.call(repo, "getGroupsPaging"), "getItems"));
			if (groups instanceof List<?> list) {
				for (Object group : list) {
					if (Poly.groupId(group) == id) {
						return Poly.groupMembers(group);
					}
				}
			}
		} catch (RuntimeException e) {
			JaceSocial.LOG.debug("[Jace Social] chat members: {}", e.toString());
		}
		return List.of();
	}

	/** A Jace Social call with this friend, through the launcher */
	static void callPlayer(String player) {
		callPlayer(player, "");
	}

	static void callPlayer(String player, String name) {
		WORK.execute(() -> {
			JsonObject body = new JsonObject();
			body.addProperty("uuid", player);
			if (post("/social/call", body)) {
				Poly.notice("Calling " + (name == null || name.isEmpty() ? "your friend" : name) + " on Jace Social...",
					"Cancel", () -> WORK.execute(() -> post("/call/hangup", null)), null, null);
			}
		});
	}

	/** One of the launcher's call buttons (mute, deafen, answer, hang up): false (and a notice) if it failed. */
	static boolean callButton(String path) {
		return post(path, null);
	}

	static ExecutorService work() {
		return WORK;
	}
}
