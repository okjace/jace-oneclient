package company.jace.menus;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import org.polyfrost.design.ui.components.TooltipPlacement;

import androidx.compose.runtime.Composer;
import androidx.compose.ui.Modifier;
import kotlin.jvm.functions.Function0;
import net.minecraft.client.gui.screens.Screen;

/**
 * The OneClient lobby's top row (Discord, notifications, settings...) is drawn by Poly+.
 * JaceMenusMixinPlugin points its icon buttons here, so Jace Record's Record button joins the
 * row, just before Discord, and the Discord button can be left out. (Editing menus is on
 * Jace Menus' page in the Right Shift menu, and Ctrl+E on any menu.)
 */
public final class LobbyHooks {
	private static final String RECORD_ICON = "assets/polyplus/mainmenu/video-recorder.svg";
	private static final String STOP_ICON = "assets/polyplus/mainmenu/stop-circle.svg";
	private static final Function0<Object> TOGGLE_RECORDING = () -> {
		RecordBridge.toggle();
		return null;
	};
	private static MethodHandle original;
	/** Poly+'s top row is going through here (else the drawn fallback button is used). */
	static volatile boolean active;

	private LobbyHooks() {}

	private static MethodHandle original() throws ReflectiveOperationException {
		if (original == null) {
			Class<?> chrome = Class.forName("org.polyfrost.polyplus.client.gui.lobbyshell.LobbyChromeKt");
			original = MethodHandles.publicLookup().findStatic(chrome, "NavIconButton-SlQvamo",
				MethodType.methodType(void.class, String.class, String.class, Function0.class, Modifier.class,
					long.class, boolean.class, String.class, TooltipPlacement.class, float.class,
					Composer.class, int.class, int.class));
		}
		return original;
	}

	/** Stands in for Poly+'s NavIconButton in the lobby's top row. */
	public static void navIconButton(String icon, String description, Function0<?> onClick, Modifier modifier,
			long tint, boolean selected, String tooltip, TooltipPlacement placement, float frameSize,
			Composer composer, int changed, int defaults) throws Throwable {
		active = true;
		boolean discord = icon != null && icon.endsWith("/discord.svg");
		if (discord && MenuConfig.get().recordButton && RecordBridge.available()) {
			boolean recording = RecordBridge.recording();
			// invokeExact needs exact types: a bare ?: would be passed as Object
			String icon2 = recording ? STOP_ICON : RECORD_ICON;
			String words = recording ? "Stop recording" : "Record";
			original().invokeExact(icon2, words,
				(Function0<?>) TOGGLE_RECORDING, (Modifier) null, 0L, recording, (String) null,
				(TooltipPlacement) null, 0f, composer, changed, defaults);
		}
		if (discord && MenuConfig.get().hideDiscord) {
			return;
		}
		original().invokeExact(icon, description, onClick, modifier, tint, selected, tooltip, placement,
			frameSize, composer, changed, defaults);
	}

	/**
	 * Stands in for Poly+'s "is the lobby screen open" check, which decides whether the lobby's
	 * scene and music keep going. Other menus opened from the lobby (Mod Menu, Options...) count
	 * too, so they show the lobby behind them and its music keeps playing.
	 */
	public static boolean lobbyBacked(Object screen) {
		if (screen == null) {
			return false;
		}
		Class<?> type = screen.getClass();
		if (type.getName().equals("org.polyfrost.polyplus.client.gui.PolyPlusLobbyScreen")) {
			return true;
		}
		if (!MenuConfig.get().lobbyEverywhere || !(screen instanceof Screen)
				|| Mc.inWorld()) {
			return false;
		}
		// Joining a world or server keeps Poly+'s own handling
		String name = type.getSimpleName();
		for (String joining : new String[] {"Loading", "Connect", "Progress", "Message", "Download", "Disconnected", "Overlay"}) {
			if (name.contains(joining)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Stands in for the lobby music's "is the lobby screen open" check (it's only asked outside
	 * a world). With Lobby music everywhere on, any menu keeps the lobby's music playing.
	 */
	public static boolean musicMenu(Object screen) {
		if (screen == null) {
			return false;
		}
		if (screen.getClass().getName().equals("org.polyfrost.polyplus.client.gui.PolyPlusLobbyScreen")) {
			return true;
		}
		return MenuConfig.get().lobbyMusic && screen instanceof Screen && !Mc.inWorld();
	}

	/** OneClient-style buttons and sliders: in every menu, while the setting is on. */
	public static boolean styledButtons() {
		return MenuConfig.get().customLooks && MenuConfig.get().lobbyButtons;
	}

	public static boolean styledSliders() {
		return MenuConfig.get().customLooks && MenuConfig.get().sliderLook;
	}
}
