package company.jace.menus.legacy.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.client.gui.widget.ButtonWidget;

@Mixin(ButtonWidget.class)
public interface ButtonWidgetAccessor {
	@Accessor("width")
	int jaceMenus$width();

	@Accessor("height")
	int jaceMenus$height();
}
