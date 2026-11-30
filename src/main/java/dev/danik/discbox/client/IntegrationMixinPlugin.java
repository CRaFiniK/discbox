package dev.danik.discbox.client;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Миксин в меню IntegrationMod подключается только вместе с самим модом:
 * без него целевого класса нет, и трогать его нельзя.
 */
public final class IntegrationMixinPlugin implements IMixinConfigPlugin {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	/** Найден ли IntegrationMod: спрашиваем загрузчик один раз. */
	private static Boolean present;

	@Override
	public void onLoad(String mixinPackage) {
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		if (present == null) {
			present = FabricLoader.getInstance().isModLoaded("integrationmod");
			LOGGER.info("discbox: IntegrationMod {}", present
					? "найден — в меню появится вкладка «Музыка»"
					: "не найден — миксин меню пропущен");
		}
		return present;
	}

	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
	}

	@Override
	public List<String> getMixins() {
		return null;
	}

	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
	}

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
	}
}
