package company.jace.socialhud;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;

/**
 * Your Poly+ party, read from Poly+ by name (PartyRepository.getParty(), a StateFlow of its
 * Party) about once a second. Nothing when Poly+ isn't installed or you're not in a party.
 */
final class Party {
	private Party() {}

	record Member(String name, boolean online, boolean leader, boolean me) {}

	static volatile List<Member> members = List.of();

	private static final String PKG = "org.polyfrost.polyplus.client.";
	private static final boolean INSTALLED = FabricLoader.getInstance().isModLoaded("polyplus");
	private static Object repo;
	private static boolean broken;

	/** From the client tick, every 20 ticks. */
	static void refresh() {
		if (!INSTALLED || broken || !Settings.partyOn) {
			members = List.of();
			return;
		}
		try {
			if (repo == null) repo = Class.forName(PKG + "party.PartyRepository", true, Party.class.getClassLoader()).getField("INSTANCE").get(null);
			Object flow = call(repo, "getParty");
			Object party = flow == null ? null : call(flow, "getValue");
			if (party == null) {
				members = List.of();
				return;
			}
			String leader = (String) call(party, "getLeader");
			String self = (String) call(repo, "localId");
			Map<String, String> polyNames = polyNames();
			List<Member> list = new ArrayList<>();
			for (Object m : (List<?>) call(party, "getMembers")) {
				String id = (String) call(m, "getPlayer");
				boolean online = Boolean.TRUE.equals(call(m, "getOnline"));
				boolean me = same(id, self);
				list.add(new Member(me ? "You" : name(id, polyNames), online || me, same(id, leader), me));
			}
			// you first, then the leader, then the rest
			list.sort((a, b) -> a.me() != b.me() ? (a.me() ? -1 : 1)
				: a.leader() != b.leader() ? (a.leader() ? -1 : 1)
				: a.name().compareToIgnoreCase(b.name()));
			members = List.copyOf(list);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			// another Poly+: the party part is left out rather than failing every second
			broken = true;
			members = List.of();
			System.err.println("[Jace Social HUD] couldn't read the Poly+ party: " + e);
		}
	}

	private static Object call(Object target, String name) throws ReflectiveOperationException {
		Method method = target.getClass().getMethod(name);
		method.setAccessible(true);
		return method.invoke(target);
	}

	/** Poly+'s own names (PlayerNamesRepository), if it has them. */
	@SuppressWarnings("unchecked")
	private static Map<String, String> polyNames() {
		try {
			Class<?> names = Class.forName(PKG + "social.PlayerNamesRepository", true, Party.class.getClassLoader());
			Object flow = names.getMethod("access$get_names$p").invoke(null);
			Object value = call(flow, "getValue");
			return value instanceof Map<?, ?> map ? (Map<String, String>) map : Map.of();
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			return Map.of();
		}
	}

	private static String name(String id, Map<String, String> polyNames) {
		String plain = id.replace("-", "").toLowerCase();
		for (Map<String, String> names : List.of(polyNames, Social.names)) {
			for (var e : names.entrySet()) {
				if (e.getKey().replace("-", "").equalsIgnoreCase(plain) && e.getValue() != null && !e.getValue().isEmpty()) return e.getValue();
			}
		}
		// someone on the same server
		try {
			var connection = Minecraft.getInstance().getConnection();
			if (connection != null) {
				UUID uuid = UUID.fromString(plain.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
				PlayerInfo info = connection.getPlayerInfo(uuid);
				if (info != null) return info.getProfile().name();
			}
		} catch (RuntimeException e) {
			// not a player id
		}
		return "Player";
	}

	private static boolean same(String a, String b) {
		return a != null && b != null && a.replace("-", "").equalsIgnoreCase(b.replace("-", ""));
	}
}
