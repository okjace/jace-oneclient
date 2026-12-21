package company.jace.discovery;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

/**
 * Server Discovery: Popular (the servers Jace picked) and From players (servers players added),
 * each with how it's doing right now, Join, Add to list and Report. Jace also gets Reports: each
 * reported server with what players said, to keep it or take it out.
 */
final class DiscoveryScreen extends Window {
	private static final int ROW = 48;
	private static final int GAP = 5;
	private static final int POPULAR = 0;
	private static final int PLAYERS = 1;
	private static final int REPORTS = 2;

	/** The last list, so the screen opens straight away next time (and is then brought up to date). */
	private static Api.Listing cached;
	private static List<Api.Reported> cachedReports;

	private Api.Listing listing = cached;
	private boolean loading;
	private List<Api.Reported> reported = cachedReports;
	private boolean loadingReports;
	private String reportsProblem;
	private int tab = POPULAR;
	private final double[] scroll = new double[3];
	private int maxScroll;
	private int listTop;
	private int listBottom;
	private final Set<String> mine = MyServers.addresses();
	private String notice;
	private int noticeColor;
	private long noticeUntil;
	/** "Take out" pressed once: the second press within a few seconds does it. */
	private final Map<String, Long> sure = new HashMap<>();
	private final Set<String> busy = new HashSet<>();

	DiscoveryScreen(Screen parent) {
		super("Server Discovery", parent);
		refresh();
	}

	// ---- loading ----

	private void refresh() {
		if (loading) return;
		loading = true;
		Api.later(Api::list, l -> {
			loading = false;
			listing = l;
			cached = l;
			if (moderator()) loadReports();
			else if (tab == REPORTS) tab = POPULAR;
		}, why -> loading = false);
	}

	private void loadReports() {
		if (loadingReports) return;
		loadingReports = true;
		Api.later(Api::reports, r -> {
			loadingReports = false;
			reported = r;
			cachedReports = r;
			reportsProblem = null;
		}, why -> {
			loadingReports = false;
			reportsProblem = why;
		});
	}

	private boolean moderator() {
		return listing != null && listing.you() != null && listing.you().moderator();
	}

	private boolean offline() {
		return listing == null || listing.offline() != null;
	}

	private void say(String text, int color) {
		notice = text;
		noticeColor = color;
		noticeUntil = System.currentTimeMillis() + 7000;
	}

	/** From the Add screen: the player's server is in now. */
	void added(Api.Entry server) {
		tab = server.popular() ? POPULAR : PLAYERS;
		say(server.name() + " is in Server Discovery now.", Look.GREEN);
		refresh();
	}

	/** From the Report screen: the report went to Jace. */
	void reportedOne(Api.Entry server) {
		if (listing != null && listing.you() != null) listing.you().reported().add(server.id());
		say("Thanks. Your report about " + server.name() + " went to Jace, who decides if it stays.", Look.GREEN);
	}

	// ---- layout and drawing ----

	@Override
	protected void layout() {
		pw = Math.min(480, this.width - 24);
		ph = this.height - 24;
		left = this.width / 2 - pw / 2;
		top = 12;
		listTop = top + 64;
		listBottom = top + ph - 34;
	}

	@Override
	protected String subtitle() {
		if (notice != null && System.currentTimeMillis() < noticeUntil) return notice;
		if (listing == null) return "Loading the servers…";
		if (listing.offline() != null) return "Only the popular servers for now. " + listing.offline();
		return "Popular servers and servers players added. Join one, or add it to your own list.";
	}

	@Override
	protected int subtitleColor() {
		if (notice != null && System.currentTimeMillis() < noticeUntil) return noticeColor;
		if (listing != null && listing.offline() != null) return 0xFFFFD27A;
		return Look.DIM;
	}

	@Override
	protected void front(GuiGraphicsExtractor g, double mx, double my, float in) {
		Api.Listing l = listing != null ? listing : new Api.Listing(Api.POPULAR, Api.REASONS, null, 0, null);

		// the tabs, and adding your own server on the right
		int tx = left + PAD;
		int ty = top + 40;
		int players = (int) l.servers().stream().filter(s -> !s.popular()).count();
		tx += tab(g, "Popular", POPULAR, tx, ty, mx, my, in);
		tx += tab(g, players > 0 ? "From players (" + players + ")" : "From players", PLAYERS, tx, ty, mx, my, in);
		if (moderator()) {
			int open = reported != null ? reported.size() : l.openReports();
			tab(g, open > 0 ? "Reports (" + open + ")" : "Reports", REPORTS, tx, ty, mx, my, in);
		}
		boolean listed = l.you() != null && l.you().listed() != null && !moderator();
		String addLabel = listed ? "You added a server" : "Add your server";
		int aw = this.font.width(addLabel) + 18;
		button(g, addLabel, left + pw - PAD - aw, ty, aw, offline() || listed ? Look.OFF_KIND : Look.ACCENT_KIND, mx, my, in,
			() -> Mc.setScreen(new AddServerScreen(this, moderator())));

		// the list
		g.fill(left + PAD, listTop - 6, left + pw - PAD, listTop - 5, Look.fade(0x40FFFFFF, in));
		if (tab == REPORTS) drawReports(g, mx, my, in);
		else drawServers(g, l, mx, my, in);

		// the bottom row
		int bw = 70;
		int by = top + ph - 26;
		button(g, "Done", left + pw - PAD - bw, by, bw, Look.PLAIN_KIND, mx, my, in, this::onClose);
		button(g, loading ? "Loading…" : "Refresh", left + pw - PAD - bw * 2 - 6, by, bw, loading ? Look.OFF_KIND : Look.PLAIN_KIND,
			mx, my, in, () -> {
				refresh();
				if (moderator()) loadReports();
			});
		String foot = tab == REPORTS
			? "Keep a server, or take it out of Server Discovery."
			: "See a server that shouldn't be here? Report it and Jace will look at it.";
		g.text(this.font, clip(foot, pw - PAD * 3 - bw * 2 - 6), left + PAD, by + 5, Look.fade(Look.DIM, in), false);
	}

	private int tab(GuiGraphicsExtractor g, String label, int which, int x, int y, double mx, double my, float in) {
		int w = this.font.width(label) + 18;
		button(g, label, x, y, w, tab == which ? Look.CHOSEN_KIND : Look.PLAIN_KIND, mx, my, in, () -> tab = which);
		return w + 4;
	}

	private void scrollTo(int contentH) {
		maxScroll = Math.max(0, contentH - (listBottom - listTop));
		scroll[tab] = Math.max(0, Math.min(maxScroll, scroll[tab]));
	}

	private void scrollBar(GuiGraphicsExtractor g, float in) {
		if (maxScroll <= 0) return;
		int trackH = listBottom - listTop;
		int barH = Math.max(16, trackH * trackH / (trackH + maxScroll));
		int barY = listTop + (int) ((trackH - barH) * (scroll[tab] / maxScroll));
		Look.round(g, left + pw - 7, barY, 3, barH, 1, Look.fade(Look.HOVERED, in));
	}

	private void empty(GuiGraphicsExtractor g, String text, float in) {
		int w = pw - PAD * 4;
		int h = Look.wrappedHeight(this.font, text, w);
		Look.wrapped(g, this.font, text, left + PAD * 2, listTop + (listBottom - listTop) / 2 - h / 2, w, Look.fade(Look.MUTED, in));
	}

	// ---- servers ----

	private void drawServers(GuiGraphicsExtractor g, Api.Listing l, double mx, double my, float in) {
		List<Api.Entry> rows = new ArrayList<>();
		for (Api.Entry s : l.servers()) {
			if (s.popular() == (tab == POPULAR)) rows.add(s);
		}
		if (rows.isEmpty()) {
			if (listing == null) empty(g, "Loading the servers…", in);
			else if (tab == PLAYERS && offline()) empty(g, "Servers players added show here once Jace Social can be reached.", in);
			else if (tab == PLAYERS) empty(g, "No one has added a server yet. Add yours with Add your server.", in);
			else empty(g, "Nothing here right now.", in);
			return;
		}
		scrollTo(rows.size() * (ROW + GAP) - GAP);
		g.enableScissor(left + 1, listTop, left + pw - 1, listBottom);
		int y = listTop - (int) Math.round(scroll[tab]);
		for (Api.Entry s : rows) {
			if (y + ROW > listTop && y < listBottom) drawServer(g, l, s, left + PAD, y, pw - PAD * 2, mx, my, in);
			y += ROW + GAP;
		}
		g.disableScissor();
		scrollBar(g, in);
	}

	private void drawServer(GuiGraphicsExtractor g, Api.Listing l, Api.Entry s, int x, int y, int w,
			double mx, double my, float in) {
		Look.round(g, x, y, w, ROW, 5, Look.fade(Look.CARD, in));
		int joinW = 40;
		int listW = 72;
		int thirdW = 58;
		int buttonsW = joinW + listW + thirdW + 8;
		int tx = x + 10;
		int textW = w - 20 - buttonsW - 10;

		// name, and for Jace how many reports it has
		String name = clip(s.name(), textW);
		g.text(this.font, name, tx, y + 7, Look.fade(Look.TEXT, in), false);
		if (moderator() && s.reports() > 0) {
			String r = s.reports() == 1 ? "1 report" : s.reports() + " reports";
			int rx = tx + this.font.width(name) + 6;
			if (rx + this.font.width(r) <= tx + textW) g.text(this.font, r, rx, y + 7, Look.fade(Look.RED, in), false);
		}

		// how it's doing right now, and its address
		Ping.Status st = Ping.get(s.address());
		String state;
		int stateColor;
		if (st == null) {
			state = "Checking…";
			stateColor = Look.DIM;
		} else if (st.ok()) {
			state = String.format(Locale.ROOT, "%,d playing", st.online());
			stateColor = Look.GREEN;
		} else {
			state = "Can't reach it";
			stateColor = Look.RED;
		}
		g.fill(tx, y + 21, tx + 4, y + 25, Look.fade(stateColor, in));
		String line2 = state + "  ·  " + s.address();
		if (!s.popular() && s.by() != null && !s.by().isBlank()) line2 += "  ·  added by " + s.by();
		g.text(this.font, clip(line2, textW - 7), tx + 7, y + 19, Look.fade(Look.MUTED, in), false);

		// what it's like: its description, or the message it shows in the server list
		String about = s.description();
		if (about == null || about.isBlank()) about = st != null && st.ok() ? st.motd() : "";
		if (!about.isBlank()) g.text(this.font, clip(about, textW), tx, y + 32, Look.fade(Look.DIM, in), false);

		// Join, Add to list, Report (or Take out)
		int by = y + (ROW - 18) / 2;
		int bx = x + w - 10 - buttonsW;
		listButton(g, "Join", bx, by, joinW, Look.ACCENT_KIND, mx, my, in, () -> MyServers.join(this, s.name(), s.address()));
		bx += joinW + 4;
		boolean inList = mine.contains(s.address().toLowerCase(Locale.ROOT));
		listButton(g, inList ? "In your list" : "Add to list", bx, by, listW, inList ? Look.OFF_KIND : Look.PLAIN_KIND, mx, my, in,
			() -> addToList(s));
		bx += listW + 4;

		Api.You you = l.you();
		boolean canTakeOut = !offline() && you != null && (you.moderator() || s.id().equals(you.listed()));
		if (busy.contains(s.id())) {
			listButton(g, "…", bx, by, thirdW, Look.OFF_KIND, mx, my, in, null);
		} else if (canTakeOut) {
			boolean asking = sure.containsKey(s.id()) && System.currentTimeMillis() - sure.get(s.id()) < 4000;
			listButton(g, asking ? "Sure?" : "Take out", bx, by, thirdW, asking ? Look.ACCENT_KIND : Look.PLAIN_KIND, mx, my, in,
				() -> takeOut(s));
		} else if (offline()) {
			listButton(g, "Report", bx, by, thirdW, Look.OFF_KIND, mx, my, in, null);
		} else if (you != null && you.reported().contains(s.id())) {
			listButton(g, "Reported", bx, by, thirdW, Look.OFF_KIND, mx, my, in, null);
		} else {
			listButton(g, "Report", bx, by, thirdW, Look.PLAIN_KIND, mx, my, in,
				() -> Mc.setScreen(new ReportScreen(this, s, listing.reasons())));
		}
	}

	/** A button in the list: only the part inside the list can be pressed. */
	private void listButton(GuiGraphicsExtractor g, String label, int x, int y, int w, int kind, double mx, double my,
			float in, Runnable action) {
		Look.button(g, this.font, label, x, y, w, 18, mx, my, kind, in);
		int t = Math.max(y, listTop);
		int b = Math.min(y + 18, listBottom);
		if (action != null && kind != Look.OFF_KIND && b > t) hits.add(new Hit(label, x, t, w, b - t, action));
	}

	private void addToList(Api.Entry s) {
		if (MyServers.add(s.name(), s.address())) {
			mine.add(s.address().toLowerCase(Locale.ROOT));
			say("Added " + s.name() + " to your server list.", Look.GREEN);
		} else {
			say("Couldn't add " + s.name() + " to your server list.", Look.RED);
		}
	}

	private void takeOut(Api.Entry s) {
		Long first = sure.get(s.id());
		if (first == null || System.currentTimeMillis() - first >= 4000) {
			sure.put(s.id(), System.currentTimeMillis());
			return;
		}
		sure.remove(s.id());
		busy.add(s.id());
		Api.later(() -> {
			Api.remove(s.id());
			return true;
		}, ok -> {
			busy.remove(s.id());
			say(s.name() + " is out of Server Discovery.", Look.GREEN);
			refresh();
			if (moderator()) loadReports();
		}, why -> {
			busy.remove(s.id());
			say(why, Look.RED);
		});
	}

	// ---- reports (Jace) ----

	private int reportHeight(Api.Reported r) {
		int lines = Math.min(4, r.reports().size()) + (r.reports().size() > 4 ? 1 : 0);
		return 8 + 10 + 2 + 10 + 4 + lines * 10 + 6 + 18 + 8;
	}

	private void drawReports(GuiGraphicsExtractor g, double mx, double my, float in) {
		if (reported == null) {
			empty(g, reportsProblem != null ? reportsProblem : "Loading the reports…", in);
			return;
		}
		if (reported.isEmpty()) {
			empty(g, "No reports right now.", in);
			return;
		}
		int contentH = 0;
		for (Api.Reported r : reported) contentH += reportHeight(r) + GAP;
		scrollTo(contentH - GAP);
		g.enableScissor(left + 1, listTop, left + pw - 1, listBottom);
		int y = listTop - (int) Math.round(scroll[tab]);
		for (Api.Reported r : reported) {
			int h = reportHeight(r);
			if (y + h > listTop && y < listBottom) drawReport(g, r, left + PAD, y, pw - PAD * 2, h, mx, my, in);
			y += h + GAP;
		}
		g.disableScissor();
		scrollBar(g, in);
	}

	private void drawReport(GuiGraphicsExtractor g, Api.Reported r, int x, int y, int w, int h,
			double mx, double my, float in) {
		Api.Entry s = r.server();
		Look.round(g, x, y, w, h, 5, Look.fade(Look.CARD, in));
		int tx = x + 10;
		int tw = w - 20;
		String count = r.reports().size() == 1 ? "1 report" : r.reports().size() + " reports";
		g.text(this.font, clip(s.name(), tw - this.font.width(count) - 8), tx, y + 8, Look.fade(Look.TEXT, in), false);
		g.text(this.font, count, x + w - 10 - this.font.width(count), y + 8, Look.fade(Look.RED, in), false);
		String where = s.address() + (s.popular() ? "  ·  popular" : s.by() != null ? "  ·  added by " + s.by() : "");
		if (!r.listed()) where += "  ·  taken out already";
		g.text(this.font, clip(where, tw), tx, y + 20, Look.fade(Look.DIM, in), false);
		int ly = y + 34;
		int shown = 0;
		for (Api.Report said : r.reports()) {
			if (shown++ == 4) break;
			String line = said.name() + ": " + said.reason() + (said.details().isBlank() ? "" : ". \"" + said.details() + "\"");
			g.text(this.font, clip(line, tw), tx, ly, Look.fade(Look.MUTED, in), false);
			ly += 10;
		}
		if (r.reports().size() > 4) {
			g.text(this.font, "and " + (r.reports().size() - 4) + " more", tx, ly, Look.fade(Look.DIM, in), false);
		}
		int by = y + h - 26;
		if (busy.contains(s.id())) {
			listButton(g, "…", tx, by, 80, Look.OFF_KIND, mx, my, in, null);
			return;
		}
		listButton(g, r.listed() ? "Keep it" : "Put it back", tx, by, 80, Look.PLAIN_KIND, mx, my, in, () -> decide(s, "keep"));
		if (r.listed()) {
			String key = "decide:" + s.id();
			boolean asking = sure.containsKey(key) && System.currentTimeMillis() - sure.get(key) < 4000;
			listButton(g, asking ? "Sure?" : "Take it out", tx + 86, by, 80, asking ? Look.ACCENT_KIND : Look.PLAIN_KIND, mx, my, in,
				() -> {
					Long first = sure.get(key);
					if (first == null || System.currentTimeMillis() - first >= 4000) {
						sure.put(key, System.currentTimeMillis());
					} else {
						sure.remove(key);
						decide(s, "remove");
					}
				});
		} else {
			listButton(g, "Clear reports", tx + 86, by, 90, Look.PLAIN_KIND, mx, my, in, () -> decide(s, "remove"));
		}
	}

	private void decide(Api.Entry s, String choice) {
		busy.add(s.id());
		Api.later(() -> {
			Api.decide(s.id(), choice);
			return true;
		}, ok -> {
			busy.remove(s.id());
			say(choice.equals("keep") ? s.name() + " stays in Server Discovery." : s.name() + " is out of Server Discovery.", Look.GREEN);
			refresh();
			loadReports();
		}, why -> {
			busy.remove(s.id());
			say(why, Look.RED);
		});
	}

	// ---- input ----

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		scroll[tab] = Math.max(0, Math.min(maxScroll, scroll[tab] - vertical * 24));
		return true;
	}
}
