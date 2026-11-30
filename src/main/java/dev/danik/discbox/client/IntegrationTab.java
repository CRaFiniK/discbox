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

	public static void open() {
		DiscboxClient.openPlayer();
	}

	public static void draw(GuiGraphicsExtractor graphics, int x, int y, int w, int h, boolean hover) {
		Theme.panel(graphics, x, y, w, h, hover ? Theme.BTN_HOVER : Theme.BTN,
				hover ? Theme.ACCENT : Theme.BORDER);
		Font font = Minecraft.getInstance().font;
		graphics.text(font, Text.tr("discbox.integration.music"), x + 6, y + h / 3,
				hover ? Theme.ACCENT : Theme.TEXT);
	}
}
