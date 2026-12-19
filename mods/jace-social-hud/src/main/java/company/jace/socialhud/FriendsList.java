package company.jace.socialhud;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The small list: "Jace Social · 3 online", then a green dot and a name for each. */
final class FriendsList {
	private FriendsList() {}

	static void draw(GuiGraphicsExtractor g) {
		if (!Settings.showList || !Link.available()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;
		List<String> on = Social.online;
		String problem = Social.problem;
		if (on.isEmpty() && problem == null && !Settings.showWhenNobody) return;

		Font font = mc.font;
		int max = Math.max(1, Math.round(Settings.maxShown));
		int shown = Math.min(on.size(), max);
		String header = problem != null ? "Jace Social" : "Jace Social · " + on.size() + " online";
		String more = on.size() > shown ? "and " + (on.size() - shown) + " more" : null;
		String note = problem != null ? problem : on.isEmpty() ? "No friends online" : null;

		int w = font.width(header);
		for (int i = 0; i < shown; i++) w = Math.max(w, font.width(on.get(i)) + 8);
		if (more != null) w = Math.max(w, font.width(more));
		if (note != null) w = Math.min(Math.max(w, font.width(note)), 180);
		w += 8;
		int lines = 1 + shown + (more != null ? 1 : 0) + (note != null ? 1 : 0);
		int h = 4 + lines * 10;

		float scale = Math.max(0.5f, Settings.scale);
		int sw = Math.round(w * scale), sh = Math.round(h * scale);
		int x = Math.max(0, Math.min(g.guiWidth() - sw, Math.round(Settings.x / 100f * g.guiWidth())));
		int y = Math.max(0, Math.min(g.guiHeight() - sh, Math.round(Settings.y / 100f * g.guiHeight())));

		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(scale, scale);
		g.fill(0, 0, w, h, Settings.background);
		int ty = 3;
		g.text(font, header, 4, ty, Settings.headerColor, false);
		ty += 10;
		for (int i = 0; i < shown; i++) {
			g.fill(4, ty + 2, 8, ty + 6, 0xFF3BD16F);
			g.text(font, on.get(i), 12, ty, Settings.nameColor, false);
			ty += 10;
		}
		if (more != null) {
			g.text(font, more, 4, ty, 0xFFAAAAAA, false);
			ty += 10;
		}
		if (note != null) {
			g.text(font, font.plainSubstrByWidth(note, w - 8), 4, ty, 0xFFAAAAAA, false);
		}
		g.pose().popMatrix();
	}
}
