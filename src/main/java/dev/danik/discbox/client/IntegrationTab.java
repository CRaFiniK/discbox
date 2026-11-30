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

	/**
	 * Вкладка ровно их геометрией: тело кнопки, рамка — акцент у выбранной и
	 * обычная линия у остальных; выбранная дополнительно заливается прозрачным
	 * акцентом внутри рамки, как их {@code so}.
	 */
	public static void draw(GuiGraphicsExtractor graphics, int x, int y, int w, int h, boolean hover,
			boolean selected) {
		int border = selected || hover ? Theme.ACCENT : Theme.BORDER;
		Theme.panel(graphics, x, y, w, h, hover ? Theme.BTN_HOVER : Theme.BTN, border);
		if (selected) {
			graphics.fill(x + 1, y + 1, x + w - 1, y + h - 1, Theme.alpha(Theme.ACCENT, 0.14f));
		}
		int tint = selected || hover ? Theme.ACCENT : Theme.TEXT_DIM;
		MenuShell.icon(graphics, MenuShell.ICON_NOTE, x + 5, y + 5, tint);
		Font font = Minecraft.getInstance().font;
		graphics.text(font, Text.fit(font, Text.tr("discbox.integration.music"), w - 26), x + 20, y + h / 3,
				selected || hover ? Theme.TEXT : Theme.TEXT_DIM, Theme.shadow());
	}
}
