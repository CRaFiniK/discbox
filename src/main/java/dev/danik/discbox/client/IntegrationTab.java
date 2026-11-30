package dev.danik.discbox.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Кнопка «Музыка» в меню IntegrationMod: миксин считает только её место, а
 * рисование и открытие плеера живут здесь, рядом с остальным интерфейсом.
 */
public final class IntegrationTab {
	private IntegrationTab() {
	}

	/** Закрывает их содержимое под нашей панелью: фон из их же темы. */
	public static void clear(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
		graphics.fill(x, y, x + w, y + h, Theme.BG);
	}

	public static void open() {
		DiscboxClient.openPlayer();
	}

	public static void draw(GuiGraphicsExtractor graphics, int x, int y, int w, int h, boolean hover) {
		draw(graphics, x, y, w, h, hover, false);
	}

	/** Вкладка в их стиле: выбранная — плашкой кнопки и акцентной рамкой. */
	public static void draw(GuiGraphicsExtractor graphics, int x, int y, int w, int h, boolean hover,
			boolean selected) {
		int body = selected ? Theme.BTN : (hover ? Theme.BTN_HOVER : Theme.HEADER);
		int border = selected ? Theme.ACCENT : (hover ? Theme.BORDER : Theme.TRACK);
		Theme.panel(graphics, x, y, w, h, body, border);
		int tint = selected || hover ? Theme.ACCENT : Theme.TEXT_DIM;
		MenuShell.icon(graphics, MenuShell.ICON_NOTE, x + 5, y + 5, tint);
		Font font = Minecraft.getInstance().font;
		graphics.text(font, Text.fit(font, Text.tr("discbox.integration.music"), w - 26), x + 20, y + h / 3,
				selected || hover ? Theme.TEXT : Theme.TEXT_DIM, Theme.shadow());
	}
}
