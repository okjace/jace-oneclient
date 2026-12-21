package company.jace.discovery;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.polyfrost.polyplus.e2e.FakeServerListScreen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

/**
 * Plays the player in the in-game test (never shipped). Opens a stand-in for Poly+'s server list,
 * checks the Server Discovery button shows on it and presses it, then uses the window the way a
 * player would, pressing its real buttons: Popular, From players, Add to list, Report, Jace's
 * Reports tab and Keep it, Add your server, and Join (into the test server). The test's own Jace
 * Social (e2e/fake_social.py) says what it was sent. Screenshots go in run/screenshots; what
 * happened goes to run/e2e-result.txt, first line PASS or FAIL.
 */
public final class E2eDriver implements ClientModInitializer {
	private static final Logger LOG = LoggerFactory.getLogger("jace-e2e");
	private static final int LIMIT = 20 * 60 * 8;
	private static final String TEST_SERVER = "127.0.0.1:25565";
	private static final HttpClient HTTP = HttpClient.newHttpClient();

	private final List<String> lines = new ArrayList<>();
	private int ticks;
	private int since;
	private int phase;
	private boolean ok = true;
	private boolean done;
	private Screen lobby;

	@Override
	public void onInitializeClient() {
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			try {
				tick(mc);
			} catch (Throwable t) {
				LOG.error("driver failed", t);
				finish(false, "the test driver threw " + t);
			}
		});
	}

	private void tick(Minecraft mc) {
		if (done) return;
		ticks++;
		since++;
		if (ticks > LIMIT) {
			finish(false, "timed out in step " + phase + " (screen " + name(Mc.screen()) + ")");
			return;
		}
		Screen screen = Mc.screen();
		switch (phase) {
			case 0 -> {
				if (screen instanceof TitleScreen && ticks > 60) {
					lobby = new FakeServerListScreen();
					Mc.setScreen(lobby);
					next();
				}
			}
			case 1 -> {
				if (since < 80) return;
				boolean showing = Spy.serversShowing(screen);
				check(showing, "the Discovery tab shows on Poly+'s Servers page");
				shot("1-lobby-tab");
				// press it the way the game does: through Fabric's click event for the screen
				float z = Lobby.zoom();
				int[] b = DiscoveryButton.box(mc, Math.round(screen.width / z), Math.round(screen.height / z));
				double x = (b[0] + b[2] / 2.0) * z;
				double y = (b[1] + b[3] / 2.0) * z;
				MouseButtonEvent click = new MouseButtonEvent(x, y, new MouseButtonInfo(0, 0));
				boolean passedOn = ScreenMouseEvents.allowMouseClick(screen).invoker().allowMouseClick(screen, click);
				check(!passedOn, "the tab took the click");
				next();
			}
			case 2 -> {
				if (screen instanceof DiscoveryScreen) {
					note("the tab opened Server Discovery in the lobby");
					next();
				} else if (since > 40) {
					check(false, "the tab opened Server Discovery (screen is " + name(screen) + ")");
					Mc.setScreen(new DiscoveryScreen(lobby));
					next();
				}
			}
			case 3 -> {
				Api.Listing listing = listing(screen);
				if (listing == null) return;
				if (since < 220) return; // the pings
				check(listing.offline() == null, "the list came from Jace Social (" + listing.offline() + ")");
				check(listing.servers().size() == 4, "4 servers listed, got " + listing.servers().size());
				shot("2-discovery");
				press(screen, l -> l.equals("menu:Jace Test Server"));
				next();
			}
			case 4 -> {
				if (since < 20) return;
				shot("3-menu");
				press(screen, l -> l.equals("Add to my servers"));
				next();
			}
			case 5 -> {
				if (since < 20) return;
				check(MyServers.addresses().contains(TEST_SERVER), "Add to my servers put the server in servers.dat");
				press(screen, l -> l.equals("menu:Jace Test Server"));
				phase = 51;
				since = 0;
			}
			case 51 -> {
				if (since < 20) return;
				shot("4-in-your-servers");
				press(screen, l -> l.equals("Report"));
				phase = 6;
				since = 0;
			}
			case 6 -> {
				if (!(screen instanceof ReportScreen)) {
					if (since > 40) finish(false, "Report didn't open the report screen");
					return;
				}
				press(screen, l -> l.equals("Doesn't work"));
				box(screen, "details").setValue("It wouldn't let me in (test)");
				next();
			}
			case 7 -> {
				if (since < 40) return;
				shot("5-report");
				press(screen, l -> l.equals("Send report"));
				next();
			}
			case 8 -> {
				if (!(screen instanceof DiscoveryScreen) || since < 20) return;
				JsonObject state = state();
				check(state != null && state.get("reports").getAsInt() == 1, "the report reached Jace Social: " + state);
				shot("6-reported");
				// now as Jace
				System.setProperty("jace.discovery.token", "test-moderator");
				press(screen, l -> l.equals("Refresh"));
				next();
			}
			case 9 -> {
				Api.Listing listing = listing(screen);
				if (listing == null || listing.you() == null || !listing.you().moderator()) {
					if (since > 400) finish(false, "Jace's list never came");
					return;
				}
				if (since < 60) return;
				next();
			}
			case 10 -> {
				if (since < 80) return;
				shot("7-reports");
				press(screen, l -> l.equals("Keep it"));
				next();
			}
			case 11 -> {
				if (since < 40) return;
				JsonObject state = state();
				check(state != null && state.get("decisions").getAsString().equals("p-test:keep"), "Keep it reached Jace Social: " + state);
				shot("8-kept");
				// Jace edits a Popular server
				press(screen, l -> l.equals("menu:Hypixel"));
				phase = 20;
				since = 0;
			}
			case 20 -> {
				if (since < 10) return;
				shot("9-jace-menu");
				press(screen, l -> l.equals("Edit"));
				next();
			}
			case 21 -> {
				if (!(screen instanceof AddServerScreen)) {
					if (since > 40) finish(false, "Edit didn't open its screen");
					return;
				}
				check(box(screen, "address").getValue().equals("mc.hypixel.net"), "Edit opened with Hypixel's address filled in");
				box(screen, "name").setValue("Hypixel Network");
				box(screen, "about").setValue("Minigames, SkyBlock and more (edited in the test)");
				next();
			}
			case 22 -> {
				if (since < 30) return;
				shot("10-edit");
				press(screen, l -> l.equals("Save"));
				next();
			}
			case 23 -> {
				if (!(screen instanceof DiscoveryScreen)) {
					if (since > 200) finish(false, "saving the edit never finished (screen " + name(screen) + ")");
					return;
				}
				if (since < 60) return;
				JsonObject state = state();
				check(state != null && state.get("edits").getAsString().equals("hypixel:Hypixel Network:popular"), "the edit reached Jace Social: " + state);
				Api.Listing listing = listing(screen);
				check(listing != null && listing.servers().stream().anyMatch(e -> e.name().equals("Hypixel Network")), "the list shows the new name");
				press(screen, l -> l.equals("menu:Wynncraft"));
				next();
			}
			case 24 -> {
				if (since < 10) return;
				press(screen, l -> l.equals("Move to From players"));
				next();
			}
			case 25 -> {
				if (since < 80) return;
				JsonObject state = state();
				check(state != null && state.get("edits").getAsString().endsWith("wynncraft:Wynncraft:players"), "Wynncraft moved to From players: " + state);
				Api.Listing listing = listing(screen);
				check(listing != null && listing.servers().stream().anyMatch(e -> e.id().equals("wynncraft") && !e.popular()), "the list shows it under From players");
				press(screen, l -> l.equals("Taken out"));
				next();
			}
			case 26 -> {
				if (since < 10) return;
				shot("11-edited");
				// a player again, to add a server
				System.setProperty("jace.discovery.token", "test-player");
				press(screen, l -> l.equals("Refresh"));
				phase = 12;
				since = 0;
			}
			case 12 -> {
				Api.Listing listing = listing(screen);
				if (listing == null || listing.you() == null || listing.you().moderator() || since < 60) return;
				press(screen, l -> l.equals("Add your server"));
				next();
			}
			case 13 -> {
				if (!(screen instanceof AddServerScreen)) {
					if (since > 40) finish(false, "Add your server didn't open its screen");
					return;
				}
				box(screen, "name").setValue("Steve's Test Survival");
				box(screen, "address").setValue("play.example.com");
				box(screen, "about").setValue("A friendly survival world (test)");
				next();
			}
			case 14 -> {
				if (since < 40) return;
				shot("12-add");
				press(screen, l -> l.equals("Add it"));
				next();
			}
			case 15 -> {
				if (!(screen instanceof DiscoveryScreen)) {
					if (since > 200) finish(false, "adding a server never finished (screen " + name(screen) + ")");
					return;
				}
				JsonObject state = state();
				check(state != null && state.get("added").getAsInt() == 1, "the new server reached Jace Social: " + state);
				next();
			}
			case 16 -> {
				if (since < 100) return;
				shot("13-added");
				press(screen, l -> l.equals("join:Jace Test Server"));
				next();
			}
			case 17 -> {
				if (mc.level == null || mc.player == null) {
					if (since > 20 * 60) finish(false, "Join didn't get into the test server (screen " + name(screen) + ")");
					return;
				}
				if (since < 100) return;
				note("joined the test server");
				shot("14-joined");
				finish(ok, null);
			}
			default -> {}
		}
	}

	private void next() {
		phase++;
		since = 0;
	}

	private void check(boolean good, String what) {
		note((good ? "ok: " : "FAIL: ") + what);
		if (!good) ok = false;
	}

	/** Presses the button whose label fits, as a click there would. */
	private void press(Screen screen, Predicate<String> label) {
		if (!(screen instanceof Window window)) {
			finish(false, "no Server Discovery window open to press on (" + name(screen) + ")");
			return;
		}
		for (Window.Hit hit : List.copyOf(window.hits)) {
			if (label.test(hit.label())) {
				note("press " + hit.label());
				window.press(hit.x() + 1, hit.y() + 1);
				return;
			}
		}
		List<String> labels = window.hits.stream().map(Window.Hit::label).toList();
		finish(false, "no such button on " + name(screen) + "; there are " + labels);
	}

	private static Api.Listing listing(Screen screen) {
		if (!(screen instanceof DiscoveryScreen)) return null;
		return (Api.Listing) field(screen, "listing");
	}

	private static EditBox box(Screen screen, String name) {
		return (EditBox) field(screen, name);
	}

	private static Object field(Object owner, String name) {
		for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
			try {
				Field field = type.getDeclaredField(name);
				field.setAccessible(true);
				return field.get(owner);
			} catch (NoSuchFieldException e) {
				// up a class
			} catch (IllegalAccessException e) {
				throw new IllegalStateException(e);
			}
		}
		throw new IllegalStateException("no field " + name);
	}

	/** What the test's Jace Social was sent. */
	private static JsonObject state() {
		try {
			HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:8100/_test/state")).build(),
				HttpResponse.BodyHandlers.ofString());
			return JsonParser.parseString(r.body()).getAsJsonObject();
		} catch (IOException | RuntimeException e) {
			return null;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		}
	}

	private static String name(Screen screen) {
		return screen == null ? "none" : screen.getClass().getName();
	}

	/** Minecraft's own screenshot (like F2), into run/screenshots, found by reflection so it fits 26.4's signature. */
	private void shot(String label) {
		try {
			Minecraft mc = Minecraft.getInstance();
			Class<?> screenshot = Class.forName("net.minecraft.client.Screenshot");
			for (Method m : screenshot.getMethods()) {
				if (!m.getName().equals("grab") || !Modifier.isStatic(m.getModifiers())) continue;
				Class<?>[] types = m.getParameterTypes();
				Object[] args = new Object[types.length];
				boolean fits = true;
				for (int i = 0; i < types.length; i++) {
					Class<?> t = types[i];
					if (t == File.class) args[i] = FabricLoader.getInstance().getGameDir().toFile();
					else if (t == String.class) args[i] = "e2e-" + label + ".png";
					else if (t == int.class) args[i] = 1;
					else if (t == boolean.class) args[i] = true;
					else if (t == Minecraft.class) args[i] = mc;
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

	private void finish(boolean good, String why) {
		if (done) return;
		done = true;
		if (why != null) note((good ? "" : "FAIL: ") + why);
		List<String> out = new ArrayList<>();
		out.add(good ? "PASS" : "FAIL");
		out.addAll(lines);
		try {
			Files.write(FabricLoader.getInstance().getGameDir().resolve("e2e-result.txt"), out);
		} catch (IOException e) {
			LOG.error("couldn't write the result", e);
		}
		LOG.info("[e2e] {}", good ? "PASS" : "FAIL");
		Minecraft.getInstance().stop();
	}
}
