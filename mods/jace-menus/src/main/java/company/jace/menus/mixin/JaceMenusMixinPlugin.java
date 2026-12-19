package company.jace.menus.mixin;

import java.util.List;
import java.util.Set;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import net.fabricmc.loader.api.FabricLoader;

/** The lobby changes apply only when Poly+ is installed. */
public final class JaceMenusMixinPlugin implements IMixinConfigPlugin {
	@Override public void onLoad(String mixinPackage) {}
	@Override public String getRefMapperConfig() { return null; }
	@Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		// the button, slider and hotbar looks work without Poly+; the lobby changes need it
		return mixinClassName.endsWith(".ButtonMixin") || mixinClassName.endsWith(".SliderMixin")
			|| mixinClassName.endsWith(".HotbarMixin") || FabricLoader.getInstance().isModLoaded("polyplus");
	}
	@Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
	@Override public List<String> getMixins() { return null; }
	private static final String CHROME = "org/polyfrost/polyplus/client/gui/lobbyshell/LobbyChromeKt";
	private static final String BUTTON = "NavIconButton-SlQvamo";
	private static final String BUTTON_DESC = "(Ljava/lang/String;Ljava/lang/String;Lkotlin/jvm/functions/Function0;"
		+ "Landroidx/compose/ui/Modifier;JZLjava/lang/String;Lorg/polyfrost/design/ui/components/TooltipPlacement;"
		+ "FLandroidx/compose/runtime/Composer;II)V";

	private static final String SCENE = "org/polyfrost/polyplus/client/lobby/LobbyScene";
	private static final String AMBIENCE = "org/polyfrost/polyplus/client/lobby/LobbyAmbience";
	private static final String LOBBY_SCREEN = "org/polyfrost/polyplus/client/gui/PolyPlusLobbyScreen";

	/** The lobby music's "is the lobby screen open" check goes through LobbyHooks.musicMenu. */
	private static void hookAmbience(ClassNode ambience) {
		int changed = 0;
		for (MethodNode method : ambience.methods) {
			if (!method.name.equals("lobbyUp")) {
				continue;
			}
			for (AbstractInsnNode insn : method.instructions) {
				if (insn instanceof TypeInsnNode check && check.getOpcode() == Opcodes.INSTANCEOF
						&& check.desc.equals(LOBBY_SCREEN)) {
					method.instructions.set(check, new MethodInsnNode(Opcodes.INVOKESTATIC,
						"company/jace/menus/LobbyHooks", "musicMenu", "(Ljava/lang/Object;)Z", false));
					changed++;
				}
			}
		}
		System.out.println("[Jace Menus] lobby music: " + changed + " checks hooked");
	}

	/** The lobby scene's "is the lobby screen open" check goes through LobbyHooks.lobbyBacked. */
	private static void hookScene(ClassNode scene) {
		int changed = 0;
		for (MethodNode method : scene.methods) {
			if (!method.name.equals("shown")) {
				continue;
			}
			for (AbstractInsnNode insn : method.instructions) {
				if (insn instanceof TypeInsnNode check && check.getOpcode() == Opcodes.INSTANCEOF
						&& check.desc.equals("org/polyfrost/polyplus/client/gui/PolyPlusLobbyScreen")) {
					method.instructions.set(check, new MethodInsnNode(Opcodes.INVOKESTATIC,
						"company/jace/menus/LobbyHooks", "lobbyBacked", "(Ljava/lang/Object;)Z", false));
					changed++;
				}
			}
		}
		System.out.println("[Jace Menus] lobby scene: " + changed + " checks hooked");
	}

	/** The lobby's top row (ProfileCluster) draws its icon buttons through LobbyHooks instead. */
	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
		if (targetClass.name.equals(AMBIENCE)) {
			hookAmbience(targetClass);
			return;
		}
		if (targetClass.name.equals(SCENE)) {
			hookScene(targetClass);
			return;
		}
		if (!targetClass.name.equals(CHROME)) {
			return;
		}
		int changed = 0;
		for (MethodNode method : targetClass.methods) {
			if (!method.name.equals("ProfileCluster")) {
				continue;
			}
			for (AbstractInsnNode insn : method.instructions) {
				if (insn instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKESTATIC
						&& call.owner.equals(CHROME) && call.name.equals(BUTTON) && call.desc.equals(BUTTON_DESC)) {
					call.owner = "company/jace/menus/LobbyHooks";
					call.name = "navIconButton";
					changed++;
				}
			}
		}
		System.out.println("[Jace Menus] lobby top row: " + changed + " buttons hooked");
	}
	@Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
