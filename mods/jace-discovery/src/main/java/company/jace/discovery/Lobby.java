package company.jace.discovery;

import net.minecraft.client.Minecraft;

/**
 * Where things are on the lobby's Servers page, so Server Discovery lines up with it. Poly+ draws
 * that page itself, so these come from a picture of it (OneClient with Poly+ 2.7.9): as parts of
 * the window, its tabs (All, Recent) start 1.7% in from the left and 17% down, the server cards
 * fill the part from 1.2% to 74% across and from about 15% to 88.5% down, and the Friends
 * panel and Play are to the right of that. Poly+'s words are about half the size of Minecraft's
 * menus at their usual size, so Server Discovery draws at 2 screen pixels to the unit (zoom).
 */
final class Lobby {
	private Lobby() {}

	record Area(int x, int y, int w, int h) {}

	/** From the top of the area to the tabs' words. */
	static final int TAB_DOWN = 10;

	/** Units of Server Discovery, in the game's menu units: 2 screen pixels each (never larger than the game's). */
	static float zoom() {
		double scale = Minecraft.getInstance().getWindow().getGuiScale();
		return (float) Math.min(1.0, 2.0 / Math.max(1.0, scale));
	}

	/** The part of the Servers page with the cards (and the tabs above them), for a screen vw × vh units. */
	static Area area(int vw, int vh) {
		int x = Math.round(vw * 0.012f);
		int tabs = Math.round(vh * 0.168f);
		int y = tabs - TAB_DOWN;
		int right = Math.round(vw * 0.743f);
		int bottom = Math.round(vh * 0.885f);
		return new Area(x, y, right - x, bottom - y);
	}

	/** Where the lobby's own tabs are (the left of "All", and the top of the words). */
	static int tabsX(int vw) {
		return area(vw, 1000).x() + 12;
	}

	static int tabsY(int vh) {
		return area(1000, vh).y() + TAB_DOWN;
	}
}
