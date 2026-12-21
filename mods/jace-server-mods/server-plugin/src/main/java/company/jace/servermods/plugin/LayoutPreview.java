package company.jace.servermods.plugin;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * A chest menu laid out the way the Jace server's resource pack does it: the title carries the
 * picture (a panel over the slot grid, a button and a label), drawn with the pack's fonts
 * (jace:menu moves sideways, jace:fNN draws the panel, jace:bNN a button, jace:tNN text, each at
 * the height in its name). It stays a chest, to see how the game itself draws it. Paper only
 * (it uses Paper's text components), so it is kept in its own class.
 */
final class LayoutPreview implements InventoryHolder {
	static final String TITLE_WORD = "Layout preview";
	private Inventory inventory;

	@Override
	public Inventory getInventory() {
		return inventory;
	}

	private static Component font(String font, String text) {
		return Component.text(text).font(Key.key("jace", font)).color(NamedTextColor.WHITE);
	}

	/** n pixels sideways with the pack's space font (negative goes left). */
	private static Component move(int n) {
		StringBuilder s = new StringBuilder();
		int left = Math.abs(n);
		for (int bit = 8; bit >= 0; bit--) {
			int step = 1 << bit;
			while (left >= step) {
				s.append((char) ((n < 0 ? 0xe010 : 0xe020) + bit));
				left -= step;
			}
		}
		return font("menu", s.toString());
	}

	static void open(Player player) {
		LayoutPreview holder = new LayoutPreview();
		// a panel 160 wide over the first two rows of slots (32x32 pieces, one pixel overlap)
		Component panel = Component.empty();
		for (String f : new String[] {"f16", "f48"}) {
			for (int i = 0; i < 5; i++) panel = panel.append(font(f, "\ue821")).append(move(-1));
			panel = panel.append(move(-160));
		}
		// a button 80 wide at y 18 (top half and bottom half), with a label on it
		String top = "\ue300", bottom = "\ue350";
		Component button = font("b18", top + "\ue010" + "\ue301" + "\ue010" + "\ue302" + "\ue010" + "\ue309")
				.append(move(-81))
				.append(font("b18", bottom + "\ue010" + "\ue351" + "\ue010" + "\ue352" + "\ue010" + "\ue359"))
				.append(move(-60))
				.append(font("t24", "PLAY"));
		Component title = panel.append(move(10)).append(button)
				.append(move(20)).append(Component.text(TITLE_WORD).color(NamedTextColor.DARK_GRAY));
		Inventory inv = Bukkit.createInventory(holder, 54, title);
		holder.inventory = inv;
		inv.setItem(40, new ItemStack(Material.DIAMOND_SWORD));
		inv.setItem(49, new ItemStack(Material.BARRIER));
		player.openInventory(inv);
	}
}
