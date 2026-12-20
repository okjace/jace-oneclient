package company.jace.socialhud;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;

/** The three panels: friends online, party and call. */
final class Elements {
	private Elements() {}

	/** Always there while Jace Social is on: says it's connected, then who's online. */
	static final Element FRIENDS = new Element("jace_social_friends", "Jace Social") {
		@Override
		String title() {
			return "Jace Social · " + Social.online.size() + " online";
		}

		@Override
		List<Line> lines() {
			if (!Social.signedIn || Minecraft.getInstance().player == null) return List.of();
			if (Social.online.isEmpty()) return List.of(new Line("No friends online", Look.MUTED, Look.AWAY));
			return names(Social.online, Look.ONLINE);
		}

		@Override
		List<Line> sample() {
			return names(List.of("Alex", "Sam", "Jordan"), Look.ONLINE);
		}

		@Override boolean on() { return Settings.friendsOn; }
		@Override void setOn(boolean on) { Settings.friendsOn = on; }
		@Override float x() { return Settings.friendsX; }
		@Override float y() { return Settings.friendsY; }
		@Override float scale() { return Settings.friendsScale; }
		@Override void place(float x, float y) { Settings.friendsX = x; Settings.friendsY = y; }
		@Override void setScale(float s) { Settings.friendsScale = s; }
		@Override float defaultX(int w, int h) { return 4; }
		@Override float defaultY(int w, int h) { return h * 0.3f; }
	};

	static final Element PARTY = new Element("jace_social_party", "Party") {
		@Override
		String title() {
			return "Party · " + Party.members.size();
		}

		@Override
		List<Line> lines() {
			if (!Social.signedIn || Minecraft.getInstance().player == null) return List.of();
			List<Party.Member> members = Party.members;
			if (members.size() < 2) return List.of(); // only you: nothing to show
			List<Line> lines = new ArrayList<>();
			int max = Math.max(1, Math.round(Settings.maxShown));
			for (int i = 0; i < Math.min(max, members.size()); i++) {
				Party.Member m = members.get(i);
				String name = m.leader() ? m.name() + " (leader)" : m.name();
				lines.add(new Line(name, m.online() ? Look.TEXT : Look.MUTED, m.online() ? Look.ONLINE : Look.AWAY));
			}
			if (members.size() > max) lines.add(new Line("and " + (members.size() - max) + " more", Look.MUTED, 0));
			return lines;
		}

		@Override
		List<Line> sample() {
			return List.of(new Line("You (leader)", Look.TEXT, Look.ONLINE), new Line("Alex", Look.TEXT, Look.ONLINE),
				new Line("Sam", Look.MUTED, Look.AWAY));
		}

		@Override boolean on() { return Settings.partyOn; }
		@Override void setOn(boolean on) { Settings.partyOn = on; }
		@Override float x() { return Settings.partyX; }
		@Override float y() { return Settings.partyY; }
		@Override float scale() { return Settings.partyScale; }
		@Override void place(float x, float y) { Settings.partyX = x; Settings.partyY = y; }
		@Override void setScale(float s) { Settings.partyScale = s; }
		@Override float defaultX(int w, int h) { return 4; }
		@Override float defaultY(int w, int h) { return h * 0.3f + FRIENDS.height * FRIENDS.scale() + 6; }
	};

	static final Element CALL = new Element("jace_social_call", "Call") {
		@Override
		String title() {
			Social.Call call = Social.call;
			if (call.room() != null) return call.room();
			return switch (call.state()) {
				case "calling" -> "Calling…";
				case "ringing" -> "Incoming call";
				default -> "In a call" + timer();
			};
		}

		@Override
		List<Line> lines() {
			if (!Social.signedIn || Minecraft.getInstance().player == null) return List.of();
			Social.Call call = Social.call;
			if (!call.active()) return List.of();
			List<Line> lines = new ArrayList<>();
			if (call.room() != null) {
				if (call.connecting()) lines.add(new Line("Joining…", Look.MUTED, 0));
				for (Social.Person p : call.people()) {
					String name = p.me() ? "You" : p.name();
					String extra = p.deafened() ? " · deafened" : p.muted() ? " · muted" : "";
					lines.add(new Line(name + extra, p.muted() || p.deafened() ? Look.MUTED : Look.TEXT,
						p.muted() || p.deafened() ? Look.RED : Look.ONLINE));
				}
				if (callSinceText() != null) lines.add(new Line(callSinceText(), Look.MUTED, 0));
				return lines;
			}
			String peer = call.peer().isEmpty() ? "Someone" : call.peer();
			switch (call.state()) {
				case "calling" -> lines.add(new Line(peer, Look.TEXT, Look.ACCENT));
				case "ringing" -> {
					lines.add(new Line(peer, Look.TEXT, Look.ACCENT));
					lines.add(new Line("/answer or /decline", Look.MUTED, 0));
				}
				default -> {
					lines.add(new Line(peer, Look.TEXT, Look.ONLINE));
					if (call.muted()) lines.add(new Line("You're muted · /mute", Look.MUTED, Look.RED));
					lines.add(new Line("/hangup to end", Look.MUTED, 0));
				}
			}
			return lines;
		}

		@Override
		List<Line> sample() {
			return List.of(new Line("Alex", Look.TEXT, Look.ONLINE), new Line("You're muted", Look.MUTED, Look.RED));
		}

		private String timer() {
			String t = callSinceText();
			return t == null ? "" : " · " + t;
		}

		private String callSinceText() {
			long since = Social.callSince;
			if (since == 0) return null;
			long s = (System.currentTimeMillis() - since) / 1000;
			return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format("%d:%02d", s / 60, s % 60);
		}

		@Override boolean on() { return Settings.callOn; }
		@Override void setOn(boolean on) { Settings.callOn = on; }
		@Override float x() { return Settings.callX; }
		@Override float y() { return Settings.callY; }
		@Override float scale() { return Settings.callScale; }
		@Override void place(float x, float y) { Settings.callX = x; Settings.callY = y; }
		@Override void setScale(float s) { Settings.callScale = s; }
		@Override float defaultX(int w, int h) { return (w - width * scale()) / 2f; }
		@Override float defaultY(int w, int h) { return 4; }
	};

	static final Element[] ALL = {FRIENDS, PARTY, CALL};
}
