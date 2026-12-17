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
 * JaceMenusMixinPlugin points its icon buttons here, so Edit menu joins the row, just before
 * Discord, and the Discord button can be left out.
 */
public final class LobbyHooks {
	private static final String EDIT_ICON = "assets/polyplus/mainmenu/edit-02.svg";
	private static final Function0<Object> OPEN_EDITOR = () -> {
		Mc.setScreen(new LobbyEditorScreen(Mc.screen()));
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
		if (discord && MenuConfig.get().showEditButton) {
			original().invokeExact(EDIT_ICON, MenuConfig.editLabel(), (Function0<?>) OPEN_EDITOR, (Modifier) null,
				0L, false, (String) null, (TooltipPlacement) null, 0f, composer, changed, defaults);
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

	private static final boolean POLY_PLUS =
		net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("polyplus");

	/** Lobby-style buttons: with Poly+'s lobby, outside a world, while the lobby look is on. */
	public static boolean lobbyButtons() {
		return POLY_PLUS && MenuConfig.get().lobbyButtons && !Mc.inWorld();
	}
}
