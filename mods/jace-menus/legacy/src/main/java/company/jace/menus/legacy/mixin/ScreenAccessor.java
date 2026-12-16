package company.jace.menus.legacy.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;

@Mixin(Screen.class)
public interface ScreenAccessor {
	@Accessor("buttons")
	List<ButtonWidget> jaceMenus$buttons();
}
