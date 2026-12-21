package company.jace.servermenus;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

/**
 * A server's chest menu as a real menu, in OneClient's look: each choice is a card with its item,
 * its name and what it says about itself, and Back, Close and page arrows sit along the bottom.
 * It's the same window underneath: a click is the same click on the same slot, so the server
 * does exactly what it would for the chest, and whatever it changes shows straight away.
 * Show as chest switches back to the chest window. A row of choices along the top (or down the
 * left) with the rest of the menu under it is the menu's categories: they show as tabs.
 */
final class MenuScreen extends Screen {
	private static final int PAD = 12;
	private static final int GAP = 6;
	private static final int CARD_H = 40;
	private static final Pattern NAV = Pattern.compile(
			"(?i)^(<<|>>|<|>|←|→|«|»)?\\s*(back|go back|close|exit|next( page)?|previous( page)?|prev( page)?|page \\d+|return)\\s*(<<|>>|<|>|←|→|«|»)?$");

	enum Kind { CARD, TAB, NAV }

	private record Choice(Slot slot, ItemStack stack, Component name, List<Component> lines, Kind kind, boolean chosen) {
		Choice as(Kind k) {
			return new Choice(slot, stack, name, lines, k, chosen);
		}
	}

	private record Hit(int x, int y, int w, int h, Choice choice, Runnable action) {
		boolean contains(double mx, double my) {
			return Look.over(mx, my, x, y, w, h);
		}
	}

	private final AbstractContainerScreen<?> chest;
	private final AbstractContainerMenu menu;
	private final Component heading;
	private final Pointer pointer = new Pointer();
	private final List<Hit> hits = new ArrayList<>();
	private final long opened = System.nanoTime();
	private double scroll;
	private int maxScroll;

	MenuScreen(AbstractContainerScreen<?> chest) {
		super(chest.getTitle());
		this.chest = chest;
		this.menu = chest.getMenu();
		Component title = Text.clean(chest.getTitle());
		this.heading = Text.blank(title) ? Component.literal("Menu") : title;
	}

	/** The menu's own slots with something worth showing, in the server's order. */
	private List<Choice> choices() {
		Minecraft mc = Minecraft.getInstance();
		List<Choice> out = new ArrayList<>();
		if (mc.player == null) return out;
		for (Slot slot : menu.slots) {
			if (slot.container == mc.player.getInventory() || !slot.hasItem()) continue;
			ItemStack stack = slot.getItem();
			// one button drawn over several slots is the same item in each: show it once
			if (out.stream().anyMatch(c -> ItemStack.isSameItemSameComponents(c.stack(), stack))) continue;
			List<Component> tooltip = Text.lines(Screen.getTooltipFromItem(mc, stack));
			Component name;
			if (tooltip.isEmpty()) {
				// a hidden tooltip: menus drawn with a resource pack hide them on their buttons,
				// so the button's own name and lore say what it is
				if (!stack.has(DataComponents.CUSTOM_NAME) && !stack.has(DataComponents.ITEM_NAME)) continue;
				name = Text.clean(stack.getHoverName());
				ItemLore lore = stack.get(DataComponents.LORE);
				if (lore != null) tooltip = Text.lines(lore.lines());
			} else {
				name = tooltip.remove(0);
			}
			if (Text.blank(name) && tooltip.isEmpty()) continue; // a filler pane
			if (filler(stack, name, tooltip)) continue;
			if (Text.blank(name)) name = Component.literal("Choose");
			out.add(new Choice(slot, stack, name, tooltip, nav(stack, name) ? Kind.NAV : Kind.CARD, chosen(stack, name, tooltip)));
		}
		return tabs(out);
	}

	/**
	 * Categories: two or more choices along the top row (or down the left column) of a chest menu,
	 * with more choices under (or beside) them, are tabs.
	 */
	private List<Choice> tabs(List<Choice> all) {
		if (!(menu instanceof ChestMenu chestMenu) || chestMenu.getRowCount() < 3) return all;
		List<Choice> top = new ArrayList<>();
		List<Choice> left = new ArrayList<>();
		int restTop = 0;
		int restLeft = 0;
		for (Choice c : all) {
			if (c.kind() == Kind.NAV) continue;
			int i = c.slot().getContainerSlot();
			if (i < 9) top.add(c); else restTop++;
			if (i % 9 == 0 && i / 9 < chestMenu.getRowCount() - 1) left.add(c); else restLeft++;
		}
		List<Choice> tabs = top.size() >= 2 && restTop >= 1 ? top : left.size() >= 2 && restLeft >= 1 ? left : List.of();
		if (tabs.isEmpty()) return all;
		List<Choice> out = new ArrayList<>();
		for (Choice c : all) out.add(tabs.contains(c) ? c.as(Kind.TAB) : c);
		return out;
	}

	private static final Pattern CHOSEN = Pattern.compile("(?i)\\b(selected|currently (viewing|selected|open)|you are here)\\b");

	/** The open category: menus mark it with a glint or say so. */
	private static boolean chosen(ItemStack stack, Component name, List<Component> lines) {
		if (stack.hasFoil()) return true;
		if (CHOSEN.matcher(name.getString()).find()) return true;
		return lines.stream().anyMatch(l -> CHOSEN.matcher(l.getString()).find());
	}

	private static boolean filler(ItemStack stack, Component name, List<Component> lines) {
		String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
		return id.endsWith("glass_pane") && lines.isEmpty() && name.getString().strip().length() <= 1;
	}

	private static boolean nav(ItemStack stack, Component name) {
		String text = name.getString().strip().toLowerCase(Locale.ROOT);
		return NAV.matcher(text).matches() || (stack.is(Items.BARRIER) && text.length() <= 20)
				|| (stack.is(Items.ARROW) && text.length() <= 20);
	}

	//#if MC >= 26.4
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		draw(graphics);
		if (pointer.poll() == Pointer.MISSED_PRESS) press(Pointer.x(), Pointer.y(), 0);
	}
	//#else
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		draw(graphics);
		if (pointer.poll() == Pointer.MISSED_PRESS) press(Pointer.x(), Pointer.y(), 0);
	}
	//#endif

	private void draw(GuiGraphicsExtractor g) {
		hits.clear();
		double mx = Pointer.x();
		double my = Pointer.y();
		float in = Math.min(1, (System.nanoTime() - opened) / 160_000_000f);
		in = 1 - (1 - in) * (1 - in);

		List<Choice> all = choices();
		List<Choice> cards = all.stream().filter(c -> c.kind() == Kind.CARD).toList();
		List<Choice> navs = all.stream().filter(c -> c.kind() == Kind.NAV).toList();
		List<Choice> tabs = all.stream().filter(c -> c.kind() == Kind.TAB).toList();

		int pw = Math.min(460, this.width - 24);
		int inner = pw - PAD * 2;
		int columns = inner >= 330 ? 2 : 1;
		int cardW = (inner - GAP * (columns - 1)) / columns;
		int rows = (cards.size() + columns - 1) / columns;
		int contentH = Math.max(CARD_H, rows * (CARD_H + GAP) - GAP);
		int header = tabs.isEmpty() ? 36 : 64;
		int footer = 36;
		int ph = Math.min(this.height - 24, header + contentH + footer + 4);
		int left = this.width / 2 - pw / 2;
		int top = this.height / 2 - ph / 2 + Math.round((1 - in) * 8);
		Look.panel(g, left, top, pw, ph, in);

		g.text(this.font, clip(heading, inner), left + PAD, top + PAD, Look.fade(Look.TEXT, in), false);
		ItemStack carried = menu.getCarried();
		String sub = carried.isEmpty() ? "Click a choice. Right-click works too, where the server uses it."
				: "You're holding " + carried.getHoverName().getString() + ". Show as chest to put it down.";
		g.text(this.font, clip(Component.literal(sub), inner), left + PAD, top + PAD + 12,
				Look.fade(carried.isEmpty() ? Look.DIM : Look.ACCENT, in), false);

		Choice hovered = null;
		if (!tabs.isEmpty()) {
			// the categories, as tabs under the title
			int ty = top + PAD + 26;
			int widths = 0;
			for (Choice c : tabs) widths += Math.min(150, this.font.width(c.name()) + 30) + 4;
			float squeeze = widths > inner ? (float) inner / widths : 1f;
			int tx = left + PAD;
			for (Choice c : tabs) {
				int w = Math.max(24, (int) ((Math.min(150, this.font.width(c.name()) + 30) + 4) * squeeze) - 4);
				boolean over = Look.over(mx, my, tx, ty, w, 22);
				if (over) hovered = c;
				int fill = c.chosen() ? Look.HOVERED : over ? Look.BUTTON_HOVER : Look.BUTTON;
				Look.round(g, tx, ty, w, 22, 5, Look.fade(fill, in));
				if (c.chosen()) g.fill(tx + 4, ty + 20, tx + w - 4, ty + 22, Look.fade(Look.ACCENT, in));
				g.item(c.stack(), tx + 3, ty + 3);
				g.text(this.font, clip(c.name(), w - 26), tx + 22, ty + 7, Look.fade(c.chosen() ? Look.TEXT : Look.MUTED, in), false);
				hits.add(new Hit(tx, ty, w, 22, c, null));
				tx += w + 4;
			}
		}

		int listTop = top + header;
		int listBottom = top + ph - footer;
		maxScroll = Math.max(0, contentH - (listBottom - listTop));
		scroll = Math.max(0, Math.min(maxScroll, scroll));
		g.enableScissor(left + 1, listTop, left + pw - 1, listBottom);
		if (cards.isEmpty()) {
			g.text(this.font, "Nothing to choose here yet.", left + PAD, listTop + 14, Look.fade(Look.MUTED, in), false);
		}
		for (int i = 0; i < cards.size(); i++) {
			Choice c = cards.get(i);
			int x = left + PAD + (i % columns) * (cardW + GAP);
			int y = listTop + (i / columns) * (CARD_H + GAP) - (int) Math.round(scroll);
			if (y + CARD_H <= listTop || y >= listBottom) continue;
			boolean over = Look.over(mx, my, x, y, cardW, CARD_H) && my >= listTop && my < listBottom;
			if (over) hovered = c;
			drawCard(g, c, x, y, cardW, over, in);
			int clipTop = Math.max(y, listTop);
			int clipBottom = Math.min(y + CARD_H, listBottom);
			hits.add(new Hit(x, clipTop, cardW, clipBottom - clipTop, c, null));
		}
		g.disableScissor();
		if (maxScroll > 0) {
			int trackH = listBottom - listTop;
			int thumbH = Math.max(16, trackH * trackH / (trackH + maxScroll));
			int thumbY = listTop + (int) ((trackH - thumbH) * (scroll / maxScroll));
			Look.round(g, left + pw - 6, thumbY, 3, thumbH, 1, Look.fade(Look.HOVERED, in));
		}

		// the bottom: the server's Back, Close and page buttons, then Show as chest
		int by = top + ph - footer + 8;
		int bx = left + PAD;
		for (Choice c : navs) {
			String label = c.name().getString().strip();
			int w = Math.min(140, this.font.width(label) + 34);
			boolean over = Look.over(mx, my, bx, by, w, 20);
			if (over) hovered = c;
			Look.round(g, bx, by, w, 20, 4, Look.fade(over ? Look.BUTTON_HOVER : Look.BUTTON, in));
			g.item(c.stack(), bx + 4, by + 2);
			g.text(this.font, clip(c.name(), w - 30), bx + 24, by + 6, Look.fade(Look.TEXT, in), false);
			hits.add(new Hit(bx, by, w, 20, c, null));
			bx += w + GAP;
		}
		String keep = "Show as chest";
		int kw = this.font.width(keep) + 16;
		int kx = left + pw - PAD - kw;
		if (kx > bx) {
			Look.button(g, this.font, keep, kx, by, kw, 20, mx, my, Look.PLAIN_KIND, in);
			hits.add(new Hit(kx, by, kw, 20, null, () -> RealMenus.keepAsChest(chest)));
		}

		if (hovered != null && (hovered.lines().size() > 2 || (hovered.kind() == Kind.TAB && !hovered.lines().isEmpty()))) {
			List<Component> tip = new ArrayList<>();
			tip.add(hovered.name());
			tip.addAll(hovered.lines());
			g.setComponentTooltipForNextFrame(this.font, tip, (int) mx, (int) my);
		}
	}

	private void drawCard(GuiGraphicsExtractor g, Choice c, int x, int y, int w, boolean over, float in) {
		Look.round(g, x, y, w, CARD_H, 6, Look.fade(over ? Look.HOVERED : Look.CARD, in));
		if (over) g.fill(x, y + 6, x + 2, y + CARD_H - 6, Look.fade(Look.ACCENT, in));
		Look.round(g, x + 8, y + 6, 28, 28, 5, Look.fade(0x80101633, in));
		g.item(c.stack(), x + 14, y + 12);
		g.itemDecorations(this.font, c.stack(), x + 14, y + 12);
		int tx = x + 44;
		int tw = w - 52;
		List<Component> lines = c.lines();
		if (lines.isEmpty()) {
			g.text(this.font, clip(c.name(), tw), tx, y + 16, Look.fade(Look.TEXT, in), false);
			return;
		}
		g.text(this.font, clip(c.name(), tw), tx, y + 7, Look.fade(Look.TEXT, in), false);
		g.text(this.font, clip(lines.get(0), tw), tx, y + 18, Look.fade(Look.MUTED, in), false);
		if (lines.size() > 1) {
			Component second = lines.size() > 2 ? Component.literal(lines.get(1).getString() + "  …") : lines.get(1);
			g.text(this.font, clip(lines.size() > 2 ? second : lines.get(1), tw), tx, y + 28, Look.fade(Look.MUTED, in), false);
		}
	}

	private Component clip(Component text, int width) {
		if (width <= 0) return Component.empty();
		if (this.font.width(text) <= width) return text;
		String plain = this.font.plainSubstrByWidth(text.getString(), Math.max(0, width - this.font.width("…")));
		return Component.literal(plain + "…").withStyle(text.getStyle());
	}

	/** The window number the server gave this menu. */
	int window() {
		return menu.containerId;
	}

	/** For the in-game test: what the menu shows, as kind and name. */
	List<String> shown() {
		return choices().stream().map(c -> c.kind() + (c.chosen() ? "*" : "") + " " + c.name().getString()).toList();
	}

	/** For the in-game test: clicks the shown choice with this name, as the mouse would. */
	boolean pressNamed(String name) {
		for (Hit h : List.copyOf(hits)) {
			if (h.choice() != null && h.choice().name().getString().strip().equalsIgnoreCase(name)) {
				return press(h.x() + h.w() / 2.0, h.y() + h.h() / 2.0, 0);
			}
		}
		return false;
	}

	/** What the server put in the window, in the log, so a menu that looks wrong can be looked into. */
	void describe() {
		Minecraft mc = Minecraft.getInstance();
		StringBuilder line = new StringBuilder("Real menu \"").append(heading.getString()).append("\" (window ")
				.append(menu.containerId).append(", ").append(menu.slots.size()).append(" slots):");
		for (Slot slot : menu.slots) {
			if (mc.player != null && slot.container == mc.player.getInventory() || !slot.hasItem()) continue;
			ItemStack stack = slot.getItem();
			line.append(' ').append(slot.index).append('=').append(BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath())
					.append(" \"").append(Text.clean(stack.getHoverName()).getString()).append('"');
			if (Screen.getTooltipFromItem(mc, stack).isEmpty()) line.append("(hidden)");
		}
		RealMenus.LOG.info(line.toString());
		RealMenus.LOG.info("Shown as: {}", String.join(", ", shown()));
	}

	// ---- input ----

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0) pointer.heardPress();
		if ((event.button() == 0 || event.button() == 1) && press(event.x(), event.y(), event.button())) return true;
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (event.button() == 0) pointer.heardRelease();
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		scroll = Math.max(0, Math.min(maxScroll, scroll - vertical * 24));
		return true;
	}

	private boolean press(double x, double y, int button) {
		for (Hit h : List.copyOf(hits)) {
			if (!h.contains(x, y)) continue;
			Mc.click();
			if (h.action() != null) {
				h.action().run();
			} else {
				Minecraft mc = Minecraft.getInstance();
				if (mc.gameMode != null && mc.player != null) {
					Slot slot = h.choice().slot();
					RealMenus.LOG.info("Clicked {} \"{}\" (slot {}) in \"{}\"", button == 1 ? "right" : "left",
							h.choice().name().getString(), slot.index, heading.getString());
					mc.gameMode.handleContainerInput(menu.containerId, slot.index, button, ContainerInput.PICKUP, mc.player);
				}
			}
			return true;
		}
		return false;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	/** Closing is closing the window, so the server knows (as Escape on the chest would). */
	@Override
	public void onClose() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) mc.player.closeContainer();
		else Mc.setScreen(null);
	}
}
