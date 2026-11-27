package dev.danik.discbox.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.minecraft.client.gui.screens.Screen;

/**
 * Точка входа ModMenu: кнопка с шестерёнкой у мода открывает плеер.
 *
 * <p>Экран возврата не нужен: плеер сам помнит, откуда его открыли. Зависимость
 * ModMenu — {@code compileOnly}, поэтому без установленного ModMenu класс просто
 * не вызывается.</p>
 */
public final class DiscboxModMenu implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return parent -> new DiscboxScreen();
	}
}
