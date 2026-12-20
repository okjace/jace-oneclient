package company.jace.social;

import java.util.List;

/**
 * Poly+'s party voice without making a party first. Poly+'s voice runs inside a party (its
 * servers hand out voice only to party members), so Join voice with no party makes one for you
 * and joins its voice straight away; friends you invite join you there. When you leave that
 * call and nobody else came, the party is left too, so it never shows up as a party you made.
 */
final class PartyCall {
	/** The party made for a call, left again when the call ends with nobody else in it */
	private static volatile String madeForCall;
	private static volatile long creatingSince;
	/** Our own invite after making a party: Poly+ handles it as usual */
	private static final ThreadLocal<Boolean> OWN_INVITE = ThreadLocal.withInitial(() -> false);

	private static volatile long checkedAt;
	private static volatile boolean voiceOn;

	/** The icon on Call buttons and menu items: a phone, drawn like Poly+'s own icons (in this jar). */
	static final String CALL_ICON = "assets/jace_social/phone.svg";

	private PartyCall() {}

	static boolean canCallWithoutParty() {
		long now = System.currentTimeMillis();
		if (now - checkedAt > 1000) {
			checkedAt = now;
			try {
				voiceOn = Poly.voiceEnabled();
			} catch (RuntimeException e) {
				voiceOn = false;
			}
		}
		return voiceOn;
	}

	private static boolean creating() {
		return System.currentTimeMillis() - creatingSince < 15_000;
	}

	/** PartyVoice.join: with no party, make one for the call and join its voice. */
	static Object join() {
		if (Poly.party() != null || !Poly.voiceEnabled()) {
			return Hooks.PASS;
		}
		if (creating()) {
			return null;
		}
		creatingSince = System.currentTimeMillis();
		JaceSocial.LOG.info("[Jace Social] starting a call: making a party for it");
		Poly.createParty(() -> {
			creatingSince = 0;
			Object party = Poly.party();
			if (party != null) {
				madeForCall = Poly.partyId(party);
				Poly.joinVoice();
			}
		});
		return null;
	}

	/** The join/leave voice key works without a party too. */
	static Object key() {
		if (Poly.party() == null && !Poly.inVoice() && Poly.voiceEnabled()) {
			join();
			Poly.notice("Starting a call: invite friends to talk", null, null, null, null);
			return null;
		}
		return Hooks.PASS;
	}

	/**
	 * Inviting a friend: a Jace Social friend gets a Jace Social call instead (through the
	 * launcher), and with no party yet one is made for the invite first.
	 */
	static Object invite(String player) {
		if (OWN_INVITE.get()) {
			return Hooks.PASS;
		}
		if (JaceChats.isJaceOnlyFriend(player)) {
			JaceChats.callPlayer(player);
			return Kt.doneJob();
		}
		if (Poly.party() != null) {
			return Hooks.PASS;
		}
		if (!creating()) {
			creatingSince = System.currentTimeMillis();
			Poly.createParty(() -> {
				creatingSince = 0;
				OWN_INVITE.set(true);
				try {
					Poly.invite(player);
				} finally {
					OWN_INVITE.set(false);
				}
			});
		}
		return Kt.doneJob();
	}

	/** A friend's menu with Call first. */
	static List<?> withCall(List<?> items, Object person) {
		for (Object item : items) {
			if ("Call".equals(Kt.call(item, "getLabel"))) {
				return items;
			}
		}
		String id = (String) Kt.call(person, "getId");
		String name = (String) Kt.call(person, "getName");
		java.util.ArrayList<Object> out = new java.util.ArrayList<>(items.size() + 1);
		out.add(Poly.menuAction("Call", CALL_ICON, () -> callFriend(id, name)));
		out.addAll(items);
		return out;
	}

	/**
	 * Calls a friend, no party needed: a Jace Social friend rings on Jace Social (the launcher runs
	 * the call); anyone else gets a Poly+ voice call, in a party made just for it, which they join
	 * from the invite. Says what happened in a notice.
	 */
	static void callFriend(String player, String name) {
		String who = name == null || name.isEmpty() ? "your friend" : name;
		if (JaceChats.isJaceFriend(player)) {
			JaceChats.callPlayer(player, name);
			return;
		}
		if (!canCallWithoutParty()) {
			Poly.notice("Party voice is off in Poly+'s settings, so " + who + " can't be called here. "
				+ "Turn on voice in Poly+ (Right Shift > Poly+ > Voice)", null, null, null, null);
			return;
		}
		Runnable ring = () -> {
			OWN_INVITE.set(true);
			try {
				Poly.invite(player);
			} finally {
				OWN_INVITE.set(false);
			}
			if (!Poly.inVoice()) {
				Poly.joinVoice();
			}
			Poly.notice("Calling " + who + ": they get an invite and you talk as soon as they join",
				"Hang up", PartyCall::hangUp, null, null);
		};
		if (Poly.party() != null) {
			ring.run();
			return;
		}
		if (creating()) {
			return;
		}
		creatingSince = System.currentTimeMillis();
		Poly.createParty(() -> {
			creatingSince = 0;
			Object party = Poly.party();
			if (party != null) {
				madeForCall = Poly.partyId(party);
			}
			ring.run();
		});
	}

	/** Ends whichever call is on: Poly+'s voice, or Jace Social's through the launcher. */
	static void hangUp() {
		if (Poly.inVoice()) {
			Kt.call(Poly.voice(), "leave");
		}
		if (Link.available()) {
			JaceChats.work().execute(() -> {
				try {
					Link.post("/call/hangup", null);
					Link.post("/voice/leave", null);
				} catch (Link.LinkException e) {
					JaceSocial.LOG.debug("[Jace Social] hang up: {}", e.getMessage());
				}
			});
		}
	}

	/** "/call" in a Poly+ chat: a party call with everyone in it. */
	static void callPolyChat(List<String> members) {
		String self = Poly.selfId();
		Runnable inviteAll = () -> {
			OWN_INVITE.set(true);
			try {
				for (String member : members) {
					if (!JaceChats.samePlayer(member, self)) {
						Poly.invite(member);
					}
				}
			} finally {
				OWN_INVITE.set(false);
			}
			Poly.joinVoice();
		};
		if (Poly.party() != null) {
			inviteAll.run();
			return;
		}
		creatingSince = System.currentTimeMillis();
		Poly.createParty(() -> {
			creatingSince = 0;
			Object party = Poly.party();
			if (party != null) {
				madeForCall = Poly.partyId(party);
			}
			inviteAll.run();
		});
	}

	/** After PartyVoice.leave */
	static void left() {
		String made = madeForCall;
		if (made == null) {
			return;
		}
		Object party = Poly.party();
		if (party == null || !made.equals(Poly.partyId(party))) {
			madeForCall = null;
			return;
		}
		if (Poly.others(party).isEmpty()) {
			madeForCall = null;
			JaceSocial.LOG.info("[Jace Social] call ended: leaving the party made for it");
			Poly.leaveParty();
		}
	}
}
