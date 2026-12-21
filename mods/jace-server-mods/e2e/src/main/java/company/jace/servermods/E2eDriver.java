package company.jace.servermods;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.function.Consumer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import dev.moon.hotwire.api.ApiStatus;
import dev.moon.hotwire.api.HotwireApi;
import dev.moon.hotwire.api.OpeningPrompt;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plays the player in the end-to-end test (never shipped). The game joins the test server
 * (--quickPlayMultiplayer); this waits for the offer screen, says yes to the resource pack, presses
 * Install on each mod the way the screen's buttons do (Session.choose), and when Hotwire asks first,
 * accepts Hotwire's own prompt and presses Install again. Each screen is held a few seconds so the
 * workflow's screenshots catch it. What happened goes to run/e2e-result.txt, first line PASS or FAIL.
 */
public final class E2eDriver implements ClientModInitializer {
	private static final Logger LOG = LoggerFactory.getLogger("jace-e2e");
	private static final String TESTMOD = "jace-e2e-testmod";
	private long layoutAt = -1;
	private static final int HOLD = 120; // ticks a screen stays up for the screenshots
	private static final int LIMIT = 20 * 60 * 8;

	private final List<String> lines = new ArrayList<>();
	private int ticks;
	private int phase;
	private int packSeenAt = -1;
	private boolean pressedPackFirst;
	private int since;
	private boolean hotwirePromptSeen;
	private boolean packAsked;
	private boolean done;
	private final List<String> order = new ArrayList<>();
	private boolean menuSeen;
	private boolean menuClicked;
	private boolean asChest;
	private boolean tabsSeen;
	private boolean gamesSeen;
	private boolean mapsSeen;
	private int current;

	@Override
	public void onInitializeClient() {
		// Hotwire's first-run tour would cover the screens under test; its opening prompt still shows
		HotwireApi.getInstance().skipOnboarding();
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			try {
				tick();
			} catch (Throwable t) {
				LOG.error("driver failed", t);
				finish(false, "the test driver threw " + t);
			}
		});
	}

	/** Minecraft's own screenshot (like F2), into run/screenshots, found by reflection so it fits 26.4's signature. */
	private void shot(String label) {
		try {
			Minecraft mc = Minecraft.getInstance();
			Class<?> screenshot = Class.forName("net.minecraft.client.Screenshot");
			for (Method m : screenshot.getMethods()) {
				if (!m.getName().equals("grab") || !Modifier.isStatic(m.getModifiers())) continue;
				Class<?>[] types = m.getParameterTypes();
				if (types.length == 2 && types[0] == Minecraft.class && types[1] == boolean.class) {
					// like pressing F2: saved in run/screenshots under the time it was taken
					m.invoke(null, mc, true);
					note("screenshot " + label + " at " + java.time.LocalTime.now().withNano(0));
					return;
				}
				Object[] args = new Object[types.length];
				boolean fits = true;
				for (int i = 0; i < types.length; i++) {
					Class<?> t = types[i];
					if (t == File.class) args[i] = FabricLoader.getInstance().getGameDir().toFile();
					else if (t == String.class) args[i] = "e2e-" + label + ".png";
					else if (t == int.class) args[i] = 1;
					else if (t == Consumer.class) args[i] = (Consumer<Object>) message -> LOG.info("[e2e] screenshot {}: {}", label, message);
					else if ((args[i] = fromGame(mc, t)) == null) fits = false;
				}
				if (fits) {
					m.invoke(null, args);
					note("screenshot " + label);
					return;
				}
			}
			note("no Screenshot.grab that fits: " + Arrays.toString(screenshot.getMethods()));
		} catch (Throwable t) {
			note("screenshot " + label + " failed: " + t);
		}
	}

	/** Something of this type the game holds (its main render target, whatever 26.4 calls the getter). */
	private static Object fromGame(Minecraft mc, Class<?> type) {
		for (Method g : Minecraft.class.getMethods()) {
			if (g.getParameterCount() == 0 && !Modifier.isStatic(g.getModifiers()) && type.isAssignableFrom(g.getReturnType())) {
				try {
					Object v = g.invoke(mc);
					if (v != null) return v;
				} catch (Throwable ignored) {
				}
			}
		}
		return null;
	}

	private void note(String line) {
		LOG.info("[e2e] {}", line);
		lines.add(line);
	}

	private void to(int next) {
		phase = next;
		since = ticks;
	}

	private boolean held() {
		return ticks - since >= HOLD;
	}

	private static String screenName() {
		Screen s = Mc.screen();
		return s == null ? "none" : s.getClass().getName();
	}

	private Session.ModState mod(String id) {
		for (Session.ModState m : Session.mods()) if (m.mod.id().equals(id)) return m;
		return null;
	}

	private static boolean over(Session.State s) {
		return switch (s) {
			case INSTALLED, ALREADY, RESTART, REJOIN, SKIPPED, FAILED -> true;
			default -> false;
		};
	}

	private void tick() {
		if (done) return;
		ticks++;
		if (ticks == LIMIT - 40) shot("9-what-was-on-screen-at-timeout");
		if (ticks > LIMIT) {
			finish(false, "timed out in step " + phase + " (screen " + screenName() + ")");
			return;
		}
		switch (phase) {
			case 0 -> { // joining; waiting for the offer screen
				// Paper asks about its resource pack while joining, before the mod list can arrive:
				// that question shows on its own first, so answer it and keep waiting for the mods.
				if (Mc.screen() instanceof OfferScreen && Session.mods().isEmpty() && !Session.packs().isEmpty() && !pressedPackFirst) {
					if (packSeenAt < 0) packSeenAt = ticks;
					if (ticks - packSeenAt == 60) shot("0-pack-question-while-joining");
					if (ticks - packSeenAt < HOLD) return;
					note("resource pack asked on its own while joining (required " + Session.packs().get(0).required() + ")");
					Session.answerPacks(true);
					note("pressed Use it on the resource pack");
					pressedPackFirst = true;
					return;
				}
				if (Mc.screen() instanceof OfferScreen && !Session.mods().isEmpty()) {
					note("offer screen open after " + ticks / 20 + "s from " + Session.serverName());
					for (Session.ModState m : Session.mods()) {
						note("offered: " + m.mod.id() + " \"" + m.mod.name() + "\" " + m.mod.size() + " bytes, "
								+ (m.mod.fromServer() ? "sent by the server" : "from " + m.mod.url()) + ", state " + m.state
								+ ", description \"" + m.mod.description() + "\"");
						if (m.state == Session.State.ASK) order.add(m.mod.id());
					}
					packAsked = !Session.packs().isEmpty();
					note("resource pack asked on the same screen: " + packAsked
							+ (packAsked ? " (required " + Session.packs().get(0).required() + ")" : ""));
					// the test mod first, then the rest
					order.sort((a, b) -> a.equals(TESTMOD) ? -1 : b.equals(TESTMOD) ? 1 : 0);
					to(1);
				}
			}
			case 1 -> { // held for a screenshot; then answer the pack
				if (ticks - since == 60) {
					packAsked = !Session.packs().isEmpty();
					note("resource pack on the same screen as the mods: " + packAsked
							+ (packAsked ? " (required " + Session.packs().get(0).required() + ")" : ""));
					shot("1-offer-screen");
				}
				if (!held()) return;
				if (!Session.packs().isEmpty()) {
					Session.answerPacks(true);
					note("pressed Use it on the resource pack");
				}
				to(2);
			}
			case 2 -> { // the next mod: wait for Hotwire to be ready, then press Install
				if (current >= order.size()) {
					to(5);
					return;
				}
				ApiStatus status = HotwireApi.getInstance().getStatus();
				if (status.state() != ApiStatus.State.READY && ticks - since < 20 * 120) return;
				Session.ModState m = mod(order.get(current));
				note("pressing Install on " + m.mod.id() + " (Hotwire " + status.state() + ")");
				Session.choose(m, true);
				to(3);
			}
			case 3 -> { // installing
				Session.ModState m = mod(order.get(current));
				if (m.state == Session.State.HOTWIRE_PROMPT && !hotwirePromptSeen) {
					hotwirePromptSeen = true;
					note(m.mod.id() + ": " + m.note + " (screen now " + screenName() + ")");
					to(4);
				} else if (over(m.state)) {
					note(m.mod.id() + " ended " + m.state + (m.note.isBlank() ? "" : ": " + m.note));
					current++;
					to(2);
				}
			}
			case 4 -> { // Hotwire's opening prompt: held for a screenshot, accepted, then Install again
				if (ticks - since == 60) shot("2-hotwire-asks-first");
				if (!held()) return;
				OpeningPrompt prompt = HotwireApi.getInstance().findOpeningPrompt();
				if (prompt != null) {
					note("Hotwire's prompt: " + prompt.getTitle() + " / " + String.join(" ", prompt.getLines()));
					prompt.accept();
					note("accepted Hotwire's prompt");
				}
				if (!(Mc.screen() instanceof OfferScreen)) Mc.setScreen(null);
				Session.open();
				to(2);
			}
			case 5 -> { // everything answered: what's on screen now (the restart question?)
				if (ticks - since == 60) shot("3-after-installing");
				if (!held()) return;
				note("screen at the end: " + screenName());
				note("restart asked for: " + Session.restartFor());
				if (!FabricLoader.getInstance().isModLoaded("jace_real_menus_3")) {
					note("Jace Real Menus isn't in this game, so no menu test");
					check();
					return;
				}
				Mc.setScreen(null);
				try {
					// the workflow sees this and has the server open its preview menu for us
					Files.writeString(FabricLoader.getInstance().getGameDir().resolve("e2e-menu-ready"),
							Minecraft.getInstance().player.getName().getString());
					note("asked the server for its preview menu");
				} catch (IOException e) {
					note("FAIL: couldn't ask for the preview menu: " + e);
				}
				to(6);
			}
			case 6 -> { // waiting for the preview menu to open as a real menu
				Screen s = Mc.screen();
				if (isMenu(s)) {
					note("the preview menu opened as a real menu, titled \"" + s.getTitle().getString() + "\"");
					List<String> shown = shown(s);
					note("it shows: " + shown);
					menuSeen = true;
					tabsSeen = shown.contains("TAB Games") && shown.contains("TAB* Store") && shown.contains("TAB Maps");
					if (!tabsSeen) note("FAIL: the categories (Games, Store open, Maps with its tooltip hidden) aren't tabs");
					// 1.0 is set aside when the game closes; the test checks the mods folder after that
					note("Jace Real Menus 1.0 still loaded for this session: "
							+ FabricLoader.getInstance().isModLoaded("jace_real_menus")
							+ "; 1.1.0: " + FabricLoader.getInstance().isModLoaded("jace_real_menus_2"));
					to(7);
				} else if (s != null && s.getClass().getName().endsWith("ContainerScreen") && ticks - since > 20 * 5) {
					note("FAIL: the preview menu stayed a chest (" + s.getClass().getName() + ")");
					check();
				} else if (ticks - since > 20 * 90) {
					note("FAIL: the preview menu never opened (screen " + screenName() + ")");
					check();
				}
			}
			case 7 -> { // held for a screenshot, then the Games tab
				if (ticks - since == 60) shot("4-real-menu");
				if (!held()) return;
				if (!pressNamed(Mc.screen(), "Games")) {
					note("FAIL: no Games tab to click");
					check();
					return;
				}
				note("clicked the Games tab (the server changes the window's title, which reopens it)");
				to(8);
			}
			case 8 -> { // the games, still as a real menu
				Screen s = Mc.screen();
				if (isMenu(s) && shown(s).contains("CARD Spleef")) {
					List<String> shown = shown(s);
					note("the Games category shows: " + shown);
					gamesSeen = shown.contains("TAB* Games") && shown.stream().filter("CARD Spleef"::equals).count() == 1
							&& shown.contains("CARD Leaderboard");
					if (!gamesSeen) note("FAIL: Games should be the open tab, with one Spleef card and the Leaderboard");
					to(9);
				} else if (s != null && s.getClass().getName().endsWith("ContainerScreen") && ticks - since > 20 * 5) {
					note("FAIL: the Games category stayed a chest after the title change");
					check();
				} else if (ticks - since > 20 * 20) {
					note("FAIL: the Games category never showed (screen " + screenName() + ")");
					check();
				}
			}
			case 9 -> { // screenshot, then click Spleef (not the Leaderboard)
				if (ticks - since == 60) shot("5-games");
				if (!held()) return;
				if (!pressNamed(Mc.screen(), "Spleef")) {
					note("FAIL: no Spleef card to click");
					check();
					return;
				}
				note("clicked Spleef on the real menu");
				menuClicked = true;
				to(10);
			}
			case 10 -> { // then the Maps tab, whose items change in place
				if (ticks - since < 40) return;
				if (!pressNamed(Mc.screen(), "Maps")) {
					note("FAIL: no Maps tab to click (screen " + screenName() + ")");
					check();
					return;
				}
				note("clicked the Maps tab (the server changes the items in place)");
				to(11);
			}
			case 11 -> {
				Screen s = Mc.screen();
				if (isMenu(s) && shown(s).contains("CARD Arena")) {
					note("the Maps category shows: " + shown(s));
					mapsSeen = true;
					Object keep = hit(s, -1);
					if (keep == null) {
						note("FAIL: no Show as chest button");
						check();
						return;
					}
					press(s, keep);
					to(12);
				} else if (ticks - since > 20 * 20) {
					note("FAIL: the Maps category never showed (screen " + screenName() + ", " + (isMenu(s) ? shown(s) : "") + ")");
					check();
				}
			}
			case 12 -> { // the same window as a chest
				if (ticks - since == 30) {
					note("after Show as chest the screen is " + screenName());
					asChest = Mc.screen() != null && Mc.screen().getClass().getName().endsWith("ContainerScreen");
					shot("6-shown-as-chest");
				}
				if (!held()) return;
				if (Minecraft.getInstance().player != null) Minecraft.getInstance().player.closeContainer();
				try {
					// the workflow sees this and has the server open a chest drawn with the resource pack
					Files.writeString(FabricLoader.getInstance().getGameDir().resolve("e2e-layout-ready"),
							Minecraft.getInstance().player.getName().getString());
				} catch (IOException e) {
					note("couldn't ask for the layout preview: " + e);
					check();
					return;
				}
				to(13);
			}
			case 13 -> { // a chest whose title draws the menu with the resource pack, as the game draws it
				Screen s = Mc.screen();
				boolean open = s != null && s.getTitle().getString().contains("Layout preview");
				if (open && layoutAt < 0) {
					layoutAt = ticks;
					note("the layout preview opened as " + s.getClass().getName());
				}
				if (layoutAt >= 0 && ticks - layoutAt == 40) shot("7-resource-pack-layout");
				if (layoutAt >= 0 && ticks - layoutAt >= 80 || ticks - since > 20 * 30) {
					if (layoutAt < 0) note("the layout preview never opened (screen " + screenName() + ")");
					if (Minecraft.getInstance().player != null) Minecraft.getInstance().player.closeContainer();
					check();
				}
			}
			default -> {}
		}
	}

	private static boolean isMenu(Screen s) {
		return s != null && s.getClass().getName().endsWith("company.jace.servermenus.MenuScreen");
	}

	@SuppressWarnings("unchecked")
	private static List<String> shown(Screen screen) {
		try {
			Method m = screen.getClass().getDeclaredMethod("shown");
			m.setAccessible(true);
			return (List<String>) m.invoke(screen);
		} catch (ReflectiveOperationException | RuntimeException e) {
			LOG.warn("[e2e] couldn't read the real menu", e);
			return List.of();
		}
	}

	/** Clicks a tab, card or button by its name, the way a mouse click in its middle does. */
	private static boolean pressNamed(Screen screen, String name) {
		if (!isMenu(screen)) return false;
		try {
			Method m = screen.getClass().getDeclaredMethod("pressNamed", String.class);
			m.setAccessible(true);
			return (boolean) m.invoke(screen, name);
		} catch (ReflectiveOperationException | RuntimeException e) {
			LOG.warn("[e2e] couldn't click the real menu", e);
			return false;
		}
	}

	/** The real menu's Show as chest button (the one hit with no choice), read from MenuScreen.hits. */
	private static Object hit(Screen screen, int unused) {
		try {
			java.lang.reflect.Field f = screen.getClass().getDeclaredField("hits");
			f.setAccessible(true);
			for (Object h : (List<?>) f.get(screen)) {
				Method m = h.getClass().getDeclaredMethod("choice");
				m.setAccessible(true);
				if (m.invoke(h) == null) return h;
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			LOG.warn("[e2e] couldn't read the real menu", e);
		}
		return null;
	}

	/** A left click in the middle of that area, through the screen's own click handling. */
	private static void press(Screen screen, Object hit) {
		try {
			int[] box = new int[4];
			String[] names = {"x", "y", "w", "h"};
			for (int i = 0; i < 4; i++) {
				Method m = hit.getClass().getDeclaredMethod(names[i]);
				m.setAccessible(true);
				box[i] = (int) m.invoke(hit);
			}
			Method press = screen.getClass().getDeclaredMethod("press", double.class, double.class, int.class);
			press.setAccessible(true);
			press.invoke(screen, box[0] + box[2] / 2.0, box[1] + box[3] / 2.0, 0);
		} catch (ReflectiveOperationException | RuntimeException e) {
			LOG.warn("[e2e] couldn't click the real menu", e);
		}
	}

	private void check() {
		boolean ok = true;
		if (FabricLoader.getInstance().isModLoaded("jace_real_menus_3")) {
			Session.ModState real = mod("jace-real-menus");
			note("Jace Real Menus offered: " + (real != null) + (real != null ? ", state " + real.state : ""));
			if (real == null || real.state != Session.State.ALREADY && real.state != Session.State.INSTALLED) {
				note("FAIL: Jace Real Menus should be offered, and go in (or be known as already in the game)");
				ok = false;
			}
			if (!menuSeen || !tabsSeen || !gamesSeen || !menuClicked || !mapsSeen || !asChest) {
				note("FAIL: real menu test: opened " + menuSeen + ", tabs " + tabsSeen + ", games " + gamesSeen + ", clicked "
						+ menuClicked + ", maps " + mapsSeen + ", shown as chest " + asChest);
				ok = false;
			}
		}
		else if (mod("jace-real-menus") != null) {
			note("FAIL: Jace Real Menus was offered (state " + mod("jace-real-menus").state + ") but isn't in the game");
			ok = false;
		}
		Session.ModState test = mod(TESTMOD);
		if (test == null) {
			note("FAIL: the test mod wasn't offered");
			ok = false;
		} else {
			boolean loaded = FabricLoader.getInstance().isModLoaded("jace_e2e_testmod");
			boolean started = "started".equals(System.getProperty("jace.e2e.testmod"));
			note("test mod: state " + test.state + ", loaded " + loaded + ", its code ran " + started);
			try {
				Path kept = Install.downloads().resolve(test.mod.sha256().substring(0, 16)).resolve(test.mod.file());
				note("test mod download kept and checked: " + (Files.isRegularFile(kept) && Install.check(kept, test.mod) == null));
			} catch (IOException e) {
				note("couldn't look for the kept download: " + e);
			}
			if (test.state == Session.State.INSTALLED) {
				if (!loaded || !started) {
					note("FAIL: said installed, but the test mod isn't running");
					ok = false;
				}
			} else if (test.state == Session.State.RESTART) {
				note("Hotwire queued the test mod for the next start");
			} else {
				note("FAIL: the test mod wasn't installed");
				ok = false;
			}
		}
		if (packAsked && !Session.packs().isEmpty()) {
			note("FAIL: the pack question is still open");
			ok = false;
		}
		try {
			note("choices file:\n" + Files.readString(FabricLoader.getInstance().getConfigDir().resolve("jace-server-mods.json")));
		} catch (IOException e) {
			note("no choices file: " + e);
		}
		finish(ok, null);
	}

	private void finish(boolean ok, String why) {
		if (done) return;
		done = true;
		if (why != null) note((ok ? "" : "FAIL: ") + why);
		List<String> out = new ArrayList<>();
		out.add(ok ? "PASS" : "FAIL");
		out.addAll(lines);
		try {
			Files.write(FabricLoader.getInstance().getGameDir().resolve("e2e-result.txt"), out);
		} catch (IOException e) {
			LOG.error("couldn't write the result", e);
		}
		LOG.info("[e2e] {}", ok ? "PASS" : "FAIL");
		Minecraft.getInstance().stop();
	}
}
