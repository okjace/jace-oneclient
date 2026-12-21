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
 * Server Discovery, as a tab of the lobby's Servers page (beside All and Recent). The lobby stays
 * as it was around it, top bar, Friends and Play included; only the part with the server cards
 * shows Server Discovery instead: sections that fold, like Realms and Servers, with Poly+'s
 * cards. Featured holds the servers Jace picked, From players the servers players added, and for
 * Jace there is Reports, to keep a reported server or take it out. A card joins its server;
 * its ⋮ menu also adds it to your list or reports it. All, Recent, Esc, or a click anywhere else
 * in the lobby go back to the lobby.
 */
final class DiscoveryScreen extends Window {
	private static final int SECTION_H = 18;
	private static final int CARD_H = 42;
	private static final int GAP = 7;
	private static final int MENU_W = 118;
	private static final int MENU_ROW = 16;

	private enum Section { REPORTS, POPULAR, PLAYERS, REMOVED }

	/** The last list, so the screen opens straight away next time (and is then brought up to date). */
	private static Api.Listing cached;
	private static List<Api.Reported> cachedReports;
	/** Folded sections, kept while the game runs. */
	private static final Set<Section> folded = new HashSet<>(Set.of(Section.REMOVED));

	private Api.Listing listing = cached;
	private boolean loading;
	private List<Api.Reported> reported = cachedReports;
	private boolean loadingReports;
	private String reportsProblem;
	private double scroll;
	private int maxScroll;
	private final Set<String> mine = MyServers.addresses();
	private String notice;
	private int noticeColor;
	private long noticeUntil;
	/** "Take out" pressed once: the second press within a few seconds does it. */
	private final Map<String, Long> sure = new HashMap<>();
	private final Set<String> busy = new HashSet<>();
	/** The server whose ⋮ menu is open, and where. */
	private Api.Entry menuFor;
	private int menuX, menuY;

	// where things go, worked out from the screen's size (see Lobby)
	private int listTop, listBottom;

	DiscoveryScreen(Screen lobby) {
		super("Server Discovery", lobby);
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
		folded.remove(server.popular() ? Section.POPULAR : Section.PLAYERS);
		say(server.name() + " is in Server Discovery now.", Look.GREEN);
		refresh();
	}

	/** From the Edit screen: Jace's change is saved. */
	void edited(Api.Entry server) {
		folded.remove(server.popular() ? Section.POPULAR : Section.PLAYERS);
		say("Saved " + server.name() + ".", Look.GREEN);
		refresh();
	}

	/** From the Report screen: the report went to Jace. */
	void reportedOne(Api.Entry server) {
		if (listing != null && listing.you() != null) listing.you().reported().add(server.id());
		say("Thanks. Your report about " + server.name() + " went to Jace, who decides if it stays.", Look.GREEN);
	}

	// ---- the page ----

	@Override
	protected void layout() {
		Lobby.Area a = Lobby.area(vw, vh);
		left = a.x();
		top = a.y();
		pw = a.w();
		ph = a.h();
		listTop = top + 34;
		listBottom = top + ph - 6;
	}

	@Override
	protected float zoom() {
		return Lobby.zoom();
	}

	/** No dimming: the lobby stays as it is, and Server Discovery takes the server cards' place. */
	@Override
	protected void drawPanel(GuiGraphicsExtractor g, float in) {
		Look.glass(g, left, top, pw, ph, 12, Look.fade(Look.PANEL, in), Look.fade(Look.EDGE, in));
	}

	@Override
	protected void front(GuiGraphicsExtractor g, double mx, double my, float in) {
		Api.Listing l = listing != null ? listing : new Api.Listing(Api.POPULAR, Api.REASONS, null, 0, null, List.of());
		List<Hit> menuHits = new ArrayList<>();

		// the tabs: All and Recent go back to the lobby's own; Discovery is this
		int ty = top + Lobby.TAB_DOWN;
		int tx = Math.max(left + 12, Lobby.tabsX(vw));
		tx = tab(g, "All", tx, ty, false, mx, my, in, this::onClose);
		tx = tab(g, "Recent", tx, ty, false, mx, my, in, this::onClose);
		tab(g, "Discovery", tx, ty, true, mx, my, in, null);

		// Add your server and Refresh, on the right like Poly+'s Add server and Direct connect
		boolean listed = l.you() != null && l.you().listed() != null && !moderator();
		String addLabel = listed ? "You added a server" : "Add your server";
		boolean canAdd = !offline() && !listed;
		int aw = Look.width(this.font, addLabel, Look.BOLD) + (canAdd ? 38 : 28);
		int rw = Look.width(this.font, "Refresh", Look.BOLD) + 22;
		int bx = left + pw - 12 - aw;
		if (canAdd) {
			// the words sit right of the +, like Poly+'s "+ Add server"
			Look.button(g, this.font, "", bx, ty - 2, aw, BUTTON_H, mx, my, Look.ACCENT_KIND, in);
			Look.plus(g, bx + 13, ty - 2 + BUTTON_H / 2, Look.fade(Look.TEXT, in));
			Look.text(g, this.font, addLabel, bx + 23, ty - 2 + (BUTTON_H - 8) / 2, Look.fade(Look.TEXT, in), Look.BOLD);
			if (!asBackdrop) hits.add(new Hit(addLabel, bx, ty - 2, aw, BUTTON_H, () -> Mc.setScreen(new AddServerScreen(this, moderator()))));
		} else {
			button(g, addLabel, bx, ty - 2, aw, Look.OFF_KIND, mx, my, in, null);
		}
		button(g, loading ? "Loading…" : "Refresh", bx - 6 - rw, ty - 2, rw, loading ? Look.OFF_KIND : Look.PLAIN_KIND, mx, my, in,
			() -> {
				refresh();
				if (moderator()) loadReports();
			});

		// what's new, or why only some servers show
		String line = status(l);
		if (line != null) {
			int lw = bx - 6 - rw - 10 - (tx + 80);
			if (lw > 40) {
				Look.text(g, this.font, Look.clip(this.font, line, lw, Look.BODY), tx + 84, ty + 3, Look.fade(lineColor(l), in), Look.BODY);
			}
		}

		// the sections
		g.enableScissor(left + 1, listTop, left + pw - 1, listBottom);
		int y = listTop - (int) Math.round(scroll);
		int start = y;
		if (moderator()) y = reportsSection(g, y, mx, my, in);
		List<Api.Entry> popular = new ArrayList<>();
		List<Api.Entry> players = new ArrayList<>();
		for (Api.Entry s : l.servers()) (s.popular() ? popular : players).add(s);
		y = serverSection(g, l, Section.POPULAR, "Featured", popular, y, mx, my, in);
		y = serverSection(g, l, Section.PLAYERS, "From players", players, y, mx, my, in);
		if (players.isEmpty() && !folded.contains(Section.PLAYERS)) {
			String why = listing == null ? "Loading…"
				: offline() ? "Servers players added show here once Jace Social can be reached."
				: "No one has added a server yet. Add yours with Add your server.";
			Look.text(g, this.font, clip(why, pw - 40), left + 18, y, Look.fade(Look.DIM, in), Look.BODY);
			y += 16;
		}
		if (moderator() && !l.removed().isEmpty()) y = removedSection(g, l.removed(), y, mx, my, in);
		g.disableScissor();
		maxScroll = Math.max(0, y - start - (listBottom - listTop));
		scroll = Math.max(0, Math.min(maxScroll, scroll));
		scrollBar(g, in);

		// the ⋮ menu, over everything, and pressed first
		if (menuFor != null) drawMenu(g, l, mx, my, in, menuHits);
		hits.addAll(0, menuHits);
	}

	private String status(Api.Listing l) {
		if (notice != null && System.currentTimeMillis() < noticeUntil) return notice;
		if (listing == null) return "Loading the servers…";
		if (l.offline() != null) return "Only the featured servers for now. " + l.offline();
		return null;
	}

	private int lineColor(Api.Listing l) {
		if (notice != null && System.currentTimeMillis() < noticeUntil) return noticeColor;
		if (l.offline() != null) return Look.YELLOW;
		return Look.DIM;
	}

	/** A tab like the lobby's All and Recent: bold words, a blue line under the chosen one. */
	private int tab(GuiGraphicsExtractor g, String label, int x, int y, boolean chosen, double mx, double my, float in,
			Runnable action) {
		int icon = chosen ? 12 : 0;
		int w = icon + Look.width(this.font, label, Look.BOLD);
		boolean hover = Look.over(mx, my, x - 3, y - 3, w + 6, 16);
		if (chosen) Look.compass(g, x + 4, y + 4, Look.fade(Look.BLUE_EDGE, in));
		Look.text(g, this.font, label, x + icon, y, Look.fade(chosen || hover ? Look.TEXT : Look.MUTED, in), Look.BOLD);
		if (chosen) Look.round(g, x, y + 12, w, 2, 1, Look.fade(Look.BLUE_EDGE, in));
		if (action != null && !asBackdrop) hits.add(new Hit(label, x - 3, y - 3, w + 6, 16, action));
		return x + w + 16;
	}

	private void scrollBar(GuiGraphicsExtractor g, float in) {
		if (maxScroll <= 0) return;
		int trackH = listBottom - listTop;
		int barH = Math.max(16, trackH * trackH / (trackH + maxScroll));
		int barY = listTop + (int) ((trackH - barH) * (scroll / maxScroll));
		Look.round(g, left + pw - 6, barY, 3, barH, 1, Look.fade(0x60FFFFFF, in));
	}

	/** A section heading that folds, like the lobby's "Realms 1" and "Servers 3". */
	private int heading(GuiGraphicsExtractor g, Section which, String label, int count, int y, double mx, double my, float in) {
		boolean open = !folded.contains(which);
		int x = left + 12;
		int w = pw - 24;
		boolean hover = Look.over(mx, my, x, y, w, SECTION_H) && my >= listTop && my < listBottom;
		int color = Look.fade(hover ? Look.TEXT : Look.MUTED, in);
		Look.chevron(g, x + 4, y + 8, open, color);
		int ix = x + 17;
		switch (which) {
			case REPORTS -> Look.flag(g, ix, y + 8, Look.fade(Look.RED, in));
			case POPULAR -> Look.globe(g, ix, y + 8, color);
			case REMOVED -> Look.cross(g, ix, y + 8, color);
			default -> Look.people(g, ix, y + 8, color);
		}
		Look.text(g, this.font, label, x + 28, y + 4, Look.fade(Look.TEXT, in), Look.BOLD);
		Look.text(g, this.font, String.valueOf(count), x + 34 + Look.width(this.font, label, Look.BOLD), y + 4,
			Look.fade(Look.DIM, in), Look.BOLD);
		listHit(label, x, y, Math.min(w, 60 + Look.width(this.font, label, Look.BOLD)), SECTION_H, () -> {
			if (!folded.remove(which)) folded.add(which);
		});
		return y + SECTION_H + 4;
	}

	/** Only the part inside the list can be pressed. */
	private void listHit(String label, int x, int y, int w, int h, Runnable action) {
		if (asBackdrop || action == null) return;
		int t = Math.max(y, listTop);
		int b = Math.min(y + h, listBottom);
		if (b > t) hits.add(new Hit(label, x, t, w, b - t, action));
	}

	// ---- servers ----

	private int serverSection(GuiGraphicsExtractor g, Api.Listing l, Section which, String label, List<Api.Entry> rows, int y,
			double mx, double my, float in) {
		y = heading(g, which, label, rows.size(), y, mx, my, in);
		if (folded.contains(which) || rows.isEmpty()) return y + 2;
		int x = left + 12;
		int w = pw - 24;
		int cols = Math.max(1, Math.min(3, (w + GAP) / (170 + GAP)));
		int cw = (w - GAP * (cols - 1)) / cols;
		for (int i = 0; i < rows.size(); i++) {
			int cx = x + (i % cols) * (cw + GAP);
			int cy = y + (i / cols) * (CARD_H + GAP);
			if (cy + CARD_H > listTop && cy < listBottom) card(g, l, rows.get(i), cx, cy, cw, mx, my, in);
		}
		int lines = (rows.size() + cols - 1) / cols;
		return y + lines * (CARD_H + GAP) + 6;
	}

	/** A server card: its picture, name, players and ping, its message; ⋮ for more, ✕ to take it out. */
	private void card(GuiGraphicsExtractor g, Api.Listing l, Api.Entry s, int x, int y, int w, double mx, double my, float in) {
		boolean inList = my >= listTop && my < listBottom;
		boolean hover = inList && Look.over(mx, my, x, y, w, CARD_H) && (menuFor == null);
		boolean open = menuFor != null && menuFor.id().equals(s.id());
		Look.glass(g, x, y, w, CARD_H, 8, Look.fade(hover ? Look.GLASS_HOVER : Look.GLASS, in),
			Look.fade(hover || open ? Look.BLUE_EDGE : Look.EDGE, in));

		Ping.Status st = Ping.get(s.address());
		int icon = CARD_H - 12;
		Favicons.draw(g, this.font, s, st, x + 6, y + 6, icon, in);

		Api.You you = l.you();
		boolean canTakeOut = !offline() && you != null && (you.moderator() || s.id().equals(you.listed()));
		int right = x + w - 8;
		int dotsX = right - 6;
		int crossX = canTakeOut ? dotsX - 14 : dotsX;
		int tx = x + 12 + icon;
		int textW = crossX - 6 - tx;

		// name, and for Jace how many reports it has
		String name = Look.clip(this.font, s.name(), textW, Look.BOLD);
		Look.text(g, this.font, name, tx, y + 6, Look.fade(Look.TEXT, in), Look.BOLD);
		if (moderator() && s.reports() > 0) {
			String r = s.reports() == 1 ? "1 report" : s.reports() + " reports";
			int rx = tx + Look.width(this.font, name, Look.BOLD) + 6;
			if (rx + Look.width(this.font, r, Look.BODY) <= tx + textW) Look.text(g, this.font, r, rx, y + 6, Look.fade(Look.RED, in), Look.BODY);
		}

		// players and ping, like "1,436 online · 35 ms"
		String state;
		int dot;
		if (st == null) {
			state = "Checking…";
			dot = Look.DIM;
		} else if (st.ok()) {
			state = String.format(Locale.ROOT, "%,d online · %d ms", st.online(), st.ms());
			dot = Look.GREEN;
		} else {
			state = "Can't reach it";
			dot = Look.RED;
		}
		Look.round(g, tx, y + 18, 4, 4, 2, Look.fade(dot, in));
		Look.text(g, this.font, Look.clip(this.font, state, textW - 7, Look.BODY), tx + 7, y + 16, Look.fade(Look.MUTED, in), Look.BODY);

		// its message: the server's own (in its colours), or what the player wrote about it
		if (st != null && st.ok() && !st.motd().isBlank()) {
			g.text(this.font, Ping.clipLegacy(this.font, st.motd(), textW), tx, y + 28, Look.fade(Look.TEXT, in), false);
		} else if (s.description() != null && !s.description().isBlank()) {
			Look.text(g, this.font, Look.clip(this.font, s.description(), textW, Look.BODY), tx, y + 28, Look.fade(Look.DIM, in), Look.BODY);
		}

		// ⋮ and ✕
		boolean dotsHover = inList && Look.over(mx, my, dotsX - 5, y + 4, 11, CARD_H - 8);
		if (dotsHover || open) Look.round(g, dotsX - 4, y + CARD_H / 2 - 8, 9, 16, 4, Look.fade(0x30FFFFFF, in));
		Look.dots(g, dotsX, y + CARD_H / 2, Look.fade(Look.TEXT, in));
		if (canTakeOut) {
			boolean asking = sure.containsKey(s.id()) && System.currentTimeMillis() - sure.get(s.id()) < 4000;
			boolean crossHover = inList && Look.over(mx, my, crossX - 5, y + CARD_H / 2 - 6, 11, 12);
			if (busy.contains(s.id())) {
				Look.text(g, this.font, "…", crossX - 3, y + CARD_H / 2 - 5, Look.fade(Look.DIM, in), Look.BODY);
			} else {
				Look.cross(g, crossX, y + CARD_H / 2, Look.fade(asking ? Look.RED : crossHover ? Look.TEXT : Look.MUTED, in));
				if (asking) {
					String sureText = "Sure? Click again";
					Look.text(g, this.font, sureText, crossX - 8 - Look.width(this.font, sureText, Look.BODY), y + CARD_H - 13,
						Look.fade(Look.RED, in), Look.BODY);
				}
				listHit("take out:" + s.name(), crossX - 5, y + CARD_H / 2 - 6, 11, 12, () -> takeOut(s));
			}
		}
		listHit("menu:" + s.name(), dotsX - 5, y + 4, 11, CARD_H - 8, () -> {
			if (open) {
				menuFor = null;
			} else {
				menuFor = s;
				menuX = dotsX + 6;
				menuY = y + CARD_H / 2 - 4;
			}
		});
		// the card itself joins
		listHit("join:" + s.name(), x, y, w, CARD_H, () -> MyServers.join(parent, s.name(), s.address()));
	}

	private void drawMenu(GuiGraphicsExtractor g, Api.Listing l, double mx, double my, float in, List<Hit> menuHits) {
		Api.Entry s = menuFor;
		Api.You you = l.you();
		boolean inList = mine.contains(s.address().toLowerCase(Locale.ROOT));
		boolean reportedIt = you != null && you.reported().contains(s.id());
		List<String> labels = new ArrayList<>();
		List<Runnable> actions = new ArrayList<>();
		labels.add("Join");
		actions.add(() -> MyServers.join(parent, s.name(), s.address()));
		labels.add(inList ? "In your servers" : "Add to my servers");
		actions.add(inList ? null : () -> addToList(s));
		if (moderator()) {
			// Jace: change it, or move it between Featured and From players
			labels.add("Edit");
			actions.add(() -> Mc.setScreen(new AddServerScreen(this, true, s)));
			labels.add(s.popular() ? "Move to From players" : "Move to Featured");
			actions.add(busy.contains(s.id()) ? null : () -> move(s));
		} else {
			labels.add(offline() ? "Report (offline)" : reportedIt ? "Reported" : "Report");
			actions.add(offline() || reportedIt || listing == null ? null : () -> Mc.setScreen(new ReportScreen(this, s, listing.reasons())));
		}

		int h = labels.size() * MENU_ROW + 8;
		int x = Math.min(menuX, vw - MENU_W - 4);
		int y = Math.min(menuY, vh - h - 4);
		Look.glass(g, x, y, MENU_W, h, 8, Look.fade(Look.MENU, in), Look.fade(Look.EDGE_LIT, in));
		for (int i = 0; i < labels.size(); i++) {
			int ry = y + 4 + i * MENU_ROW;
			Runnable action = actions.get(i);
			boolean hover = action != null && Look.over(mx, my, x + 3, ry, MENU_W - 6, MENU_ROW);
			if (hover) Look.round(g, x + 3, ry, MENU_W - 6, MENU_ROW, 5, Look.fade(0x2EFFFFFF, in));
			Look.text(g, this.font, labels.get(i), x + 10, ry + 4, Look.fade(action == null ? Look.DIM : Look.TEXT, in), Look.BODY);
			if (action != null && !asBackdrop) {
				String label = labels.get(i);
				menuHits.add(new Hit(label, x + 3, ry, MENU_W - 6, MENU_ROW, () -> {
					menuFor = null;
					action.run();
				}));
			}
		}
		// a click anywhere else just closes the menu
		if (!asBackdrop) menuHits.add(new Hit("close menu", 0, 0, vw, vh, () -> menuFor = null));
	}

	private void addToList(Api.Entry s) {
		if (MyServers.add(s.name(), s.address())) {
			mine.add(s.address().toLowerCase(Locale.ROOT));
			say("Added " + s.name() + " to your servers.", Look.GREEN);
		} else {
			say("Couldn't add " + s.name() + " to your servers.", Look.RED);
		}
	}

	/** Jace moves a server between Featured and From players. */
	private void move(Api.Entry s) {
		boolean toPopular = !s.popular();
		busy.add(s.id());
		Api.later(() -> Api.edit(s.id(), null, null, null, toPopular), moved -> {
			busy.remove(s.id());
			folded.remove(toPopular ? Section.POPULAR : Section.PLAYERS);
			say(s.name() + (toPopular ? " is Featured now." : " is under From players now."), Look.GREEN);
			refresh();
		}, why -> {
			busy.remove(s.id());
			say(why, Look.RED);
		});
	}

	// ---- taken out (Jace) ----

	/** The servers taken out, folded at first; each can be put back. */
	private int removedSection(GuiGraphicsExtractor g, List<Api.Entry> rows, int y, double mx, double my, float in) {
		y = heading(g, Section.REMOVED, "Taken out", rows.size(), y, mx, my, in);
		if (folded.contains(Section.REMOVED)) return y + 2;
		int x = left + 12;
		int w = pw - 24;
		int cols = Math.max(1, Math.min(3, (w + GAP) / (170 + GAP)));
		int cw = (w - GAP * (cols - 1)) / cols;
		int h = 30;
		for (int i = 0; i < rows.size(); i++) {
			Api.Entry s = rows.get(i);
			int cx = x + (i % cols) * (cw + GAP);
			int cy = y + (i / cols) * (h + GAP);
			if (cy + h <= listTop || cy >= listBottom) continue;
			Look.glass(g, cx, cy, cw, h, 8, Look.fade(0x50303844, in), Look.fade(Look.EDGE, in));
			int bw = 74;
			int tw = cw - bw - 22;
			Look.text(g, this.font, Look.clip(this.font, s.name(), tw, Look.BOLD), cx + 10, cy + 6, Look.fade(Look.MUTED, in), Look.BOLD);
			String where = s.address() + (s.popular() ? " · was Featured" : "");
			Look.text(g, this.font, clip(where, tw), cx + 10, cy + 17, Look.fade(Look.DIM, in), Look.BODY);
			int bx = cx + cw - bw - 8;
			int byy = cy + (h - BUTTON_H) / 2;
			if (busy.contains(s.id())) listButton(g, "…", bx, byy, bw, Look.OFF_KIND, mx, my, in, null);
			else listButton(g, "Put it back", bx, byy, bw, Look.PLAIN_KIND, mx, my, in, () -> decide(s, "keep"));
		}
		int lines = (rows.size() + cols - 1) / cols;
		return y + lines * (h + GAP) + 6;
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
		int lines = Math.min(3, r.reports().size()) + (r.reports().size() > 3 ? 1 : 0);
		return 8 + 12 + 11 + lines * 10 + 6 + BUTTON_H + 8;
	}

	private int reportsSection(GuiGraphicsExtractor g, int y, double mx, double my, float in) {
		int count = reported != null ? reported.size() : listing != null ? listing.openReports() : 0;
		y = heading(g, Section.REPORTS, "Reports", count, y, mx, my, in);
		if (folded.contains(Section.REPORTS)) return y + 2;
		if (reported == null || reported.isEmpty()) {
			String why = reported == null ? (reportsProblem != null ? reportsProblem : "Loading the reports…") : "No reports right now.";
			Look.text(g, this.font, clip(why, pw - 40), left + 18, y, Look.fade(Look.DIM, in), Look.BODY);
			return y + 18;
		}
		int x = left + 12;
		int w = pw - 24;
		int cols = Math.max(1, Math.min(2, (w + GAP) / (240 + GAP)));
		int cw = (w - GAP * (cols - 1)) / cols;
		int rowTop = y;
		int rowH = 0;
		for (int i = 0; i < reported.size(); i++) {
			Api.Reported r = reported.get(i);
			if (i % cols == 0 && i > 0) {
				rowTop += rowH + GAP;
				rowH = 0;
			}
			int h = reportHeight(r);
			int cx = x + (i % cols) * (cw + GAP);
			if (rowTop + h > listTop && rowTop < listBottom) reportCard(g, r, cx, rowTop, cw, h, mx, my, in);
			rowH = Math.max(rowH, h);
		}
		return rowTop + rowH + GAP + 6;
	}

	private void reportCard(GuiGraphicsExtractor g, Api.Reported r, int x, int y, int w, int h, double mx, double my, float in) {
		Api.Entry s = r.server();
		Look.glass(g, x, y, w, h, 8, Look.fade(Look.GLASS, in), Look.fade(0x66F87171, in));
		int tx = x + 10;
		int tw = w - 20;
		String count = r.reports().size() == 1 ? "1 report" : r.reports().size() + " reports";
		int cw = Look.width(this.font, count, Look.BOLD);
		Look.text(g, this.font, Look.clip(this.font, s.name(), tw - cw - 8, Look.BOLD), tx, y + 8, Look.fade(Look.TEXT, in), Look.BOLD);
		Look.text(g, this.font, count, x + w - 10 - cw, y + 8, Look.fade(Look.RED, in), Look.BOLD);
		String where = s.address() + (s.popular() ? " · featured" : s.by() != null ? " · added by " + s.by() : "");
		if (!r.listed()) where += " · taken out already";
		Look.text(g, this.font, clip(where, tw), tx, y + 20, Look.fade(Look.DIM, in), Look.BODY);
		int ly = y + 31;
		int shown = 0;
		for (Api.Report said : r.reports()) {
			if (shown++ == 3) break;
			String line = said.name() + ": " + said.reason() + (said.details().isBlank() ? "" : ". \"" + said.details() + "\"");
			Look.text(g, this.font, clip(line, tw), tx, ly, Look.fade(Look.MUTED, in), Look.BODY);
			ly += 10;
		}
		if (r.reports().size() > 3) {
			Look.text(g, this.font, "and " + (r.reports().size() - 3) + " more", tx, ly, Look.fade(Look.DIM, in), Look.BODY);
		}
		int by = y + h - 8 - BUTTON_H;
		if (busy.contains(s.id())) {
			listButton(g, "…", tx, by, 80, Look.OFF_KIND, mx, my, in, null);
			return;
		}
		listButton(g, r.listed() ? "Keep it" : "Put it back", tx, by, 80, Look.ACCENT_KIND, mx, my, in, () -> decide(s, "keep"));
		if (r.listed()) {
			String key = "decide:" + s.id();
			boolean asking = sure.containsKey(key) && System.currentTimeMillis() - sure.get(key) < 4000;
			listButton(g, asking ? "Sure?" : "Take it out", tx + 86, by, 86, asking ? Look.DANGER_KIND : Look.PLAIN_KIND, mx, my, in,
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
			listButton(g, "Clear reports", tx + 86, by, 96, Look.PLAIN_KIND, mx, my, in, () -> decide(s, "remove"));
		}
	}

	/** A pill in the list: only the part inside the list can be pressed. */
	private void listButton(GuiGraphicsExtractor g, String label, int x, int y, int w, int kind, double mx, double my,
			float in, Runnable action) {
		Look.button(g, this.font, label, x, y, w, BUTTON_H, mx, my, kind, in);
		if (kind != Look.OFF_KIND) listHit(label, x, y, w, BUTTON_H, action);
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

	/** A click outside Server Discovery (on the lobby around it) goes back to the lobby. */
	@Override
	protected boolean pressedNothing(double x, double y) {
		if (!Look.over(x, y, left, top, pw, ph)) {
			onClose();
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		menuFor = null;
		scroll = Math.max(0, Math.min(maxScroll, scroll - vertical * 24));
		return true;
	}
}
