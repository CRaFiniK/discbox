package dev.danik.discbox.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Иконки рисуются прямоугольниками: не нужны текстуры, шрифт с юникод-глифами
 * и не зависит от ресурспаков пользователя.
 */
final class Icons {
	private Icons() {
	}

	/** Треугольник «play» с вершиной справа. */
	static void play(GuiGraphicsExtractor graphics, int centerX, int centerY, int size, int color) {
		triangle(graphics, centerX - size / 2, centerY, size, color, true);
	}

	/** Треугольник «play» с вершиной слева. */
	static void playLeft(GuiGraphicsExtractor graphics, int rightX, int centerY, int size, int color) {
		triangle(graphics, rightX - size + 1, centerY, size, color, false);
	}

	private static void triangle(GuiGraphicsExtractor graphics, int leftX, int centerY, int size, int color, boolean pointRight) {
		for (int i = 0; i < size; i++) {
			int height = Math.max(1, Math.round(size * (1f - i / (float) size)));
			int columnX = pointRight ? leftX + i : leftX + size - 1 - i;
			int top = centerY - height / 2;
			graphics.fill(columnX, top, columnX + 1, top + height, color);
		}
	}

	static void pause(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		graphics.fill(centerX - 4, centerY - 5, centerX - 1, centerY + 5, color);
		graphics.fill(centerX + 1, centerY - 5, centerX + 4, centerY + 5, color);
	}

	static void next(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		play(graphics, centerX - 1, centerY, 8, color);
		graphics.fill(centerX + 4, centerY - 5, centerX + 6, centerY + 5, color);
	}

	static void previous(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		graphics.fill(centerX - 6, centerY - 5, centerX - 4, centerY + 5, color);
		playLeft(graphics, centerX + 5, centerY, 8, color);
	}

	/** Динамик: корпус, рупор и «волны» по текущей громкости. */
	static void speaker(GuiGraphicsExtractor graphics, int x, int y, float volume, int color) {
		graphics.fill(x, y + 4, x + 2, y + 8, color);
		graphics.fill(x + 2, y + 3, x + 3, y + 9, color);
		graphics.fill(x + 3, y + 2, x + 4, y + 10, color);
		graphics.fill(x + 4, y + 1, x + 5, y + 11, color);

		if (volume <= 0.001f) {
			graphics.fill(x + 7, y + 4, x + 8, y + 5, color);
			graphics.fill(x + 8, y + 5, x + 9, y + 6, color);
			graphics.fill(x + 9, y + 6, x + 10, y + 7, color);
			graphics.fill(x + 8, y + 6, x + 9, y + 7, color);
			graphics.fill(x + 9, y + 5, x + 10, y + 6, color);
			graphics.fill(x + 7, y + 7, x + 8, y + 8, color);
			return;
		}

		graphics.fill(x + 7, y + 5, x + 8, y + 7, color);
		if (volume > 0.35f) {
			graphics.fill(x + 9, y + 3, x + 10, y + 9, color);
		}
		if (volume > 0.7f) {
			graphics.fill(x + 11, y + 1, x + 12, y + 11, color);
		}
	}

	/** Лупа. */
	static void search(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		int left = centerX - 5;
		int top = centerY - 5;
		graphics.fill(left, top, left + 6, top + 1, color);
		graphics.fill(left, top + 5, left + 6, top + 6, color);
		graphics.fill(left, top + 1, left + 1, top + 5, color);
		graphics.fill(left + 5, top + 1, left + 6, top + 5, color);
		graphics.fill(left + 5, top + 5, left + 7, top + 6, color);
		graphics.fill(left + 6, top + 6, left + 8, top + 7, color);
		graphics.fill(left + 7, top + 7, left + 9, top + 8, color);
	}

	/** Эквалайзер — значок «Моей волны». */
	static void equalizer(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		int[] heights = {6, 10, 8, 4};
		for (int i = 0; i < heights.length; i++) {
			int barX = centerX - 5 + i * 3;
			int top = centerY - heights[i] / 2;
			graphics.fill(barX, top, barX + 2, top + heights[i], color);
		}
	}

	/** Стрелка вправо — вход по токену. */
	static void enter(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		graphics.fill(centerX - 5, centerY - 1, centerX + 2, centerY + 1, color);
		play(graphics, centerX + 2, centerY, 6, color);
		graphics.fill(centerX - 6, centerY - 4, centerX - 5, centerY + 4, color);
	}
}
