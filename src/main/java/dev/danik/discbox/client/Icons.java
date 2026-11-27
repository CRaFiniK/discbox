package dev.danik.discbox.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Иконки рисуются прямоугольниками: не нужны текстуры, шрифт с юникод-глифами
 * и не зависит от ресурспаков пользователя.
 */
final class Icons {
	private Icons() {
	}

	/** Ползунки эквалайзера: три дорожки с ручками на разной высоте. */
	static void sliders(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		int top = centerY - 4;
		int[] knob = {2, 6, 1};
		for (int i = 0; i < 3; i++) {
			int x = centerX - 5 + i * 4;
			graphics.fill(x, top, x + 1, top + 9, Theme.alpha(color, 0.5f));
			graphics.fill(x - 1, top + knob[i], x + 2, top + knob[i] + 2, color);
		}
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

	/** Пауза обычного размера (кнопки экрана). */
	static void pause(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		pause(graphics, centerX, centerY, 10, color);
	}

	/**
	 * Пауза высотой ровно {@code size} px: две плашки с зазором.
	 * Мелкая (7) — для карточки HUD, обычная (10) — для кнопок экрана.
	 */
	static void pause(GuiGraphicsExtractor graphics, int centerX, int centerY, int size, int color) {
		int top = centerY - size / 2;
		int wide = Math.max(1, size / 3);
		int gap = Math.max(1, size / 8);
		graphics.fill(centerX - gap - wide, top, centerX - gap, top + size, color);
		graphics.fill(centerX + gap, top, centerX + gap + wide, top + size, color);
	}

	static void next(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		play(graphics, centerX - 1, centerY, 8, color);
		graphics.fill(centerX + 4, centerY - 5, centerX + 6, centerY + 5, color);
	}

	static void previous(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		graphics.fill(centerX - 6, centerY - 5, centerX - 4, centerY + 5, color);
		playLeft(graphics, centerX + 5, centerY, 8, color);
	}

	/** Мелкий «следующий»: треугольник и черта у его вершины. */
	static void nextSmall(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		play(graphics, centerX - 2, centerY, 7, color);
		graphics.fill(centerX + 2, centerY - 3, centerX + 4, centerY + 4, color);
	}

	/** Мелкий «предыдущий»: черта и треугольник вершиной влево. */
	static void previousSmall(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		graphics.fill(centerX - 4, centerY - 3, centerX - 2, centerY + 4, color);
		playLeft(graphics, centerX + 4, centerY, 7, color);
	}

	/** Мелкий динамик для карточки HUD. */
	static void speakerSmall(GuiGraphicsExtractor graphics, int x, int y, float volume, int color) {
		graphics.fill(x, y + 3, x + 2, y + 6, color);
		graphics.fill(x + 2, y + 2, x + 3, y + 7, color);
		graphics.fill(x + 3, y + 1, x + 4, y + 8, color);

		if (volume <= 0.001f) {
			// крестик «звук выключен»
			graphics.fill(x + 6, y + 3, x + 7, y + 4, color);
			graphics.fill(x + 8, y + 4, x + 9, y + 5, color);
			graphics.fill(x + 7, y + 4, x + 8, y + 5, color);
			graphics.fill(x + 7, y + 5, x + 8, y + 6, color);
			graphics.fill(x + 6, y + 5, x + 7, y + 6, color);
			graphics.fill(x + 8, y + 5, x + 9, y + 6, color);
			return;
		}

		// неактивные «волны» тоже рисуем, только приглушённо: значок всегда
		// занимает одну и ту же ширину, и отступ от края не «плавает» с громкостью
		int faint = Theme.alpha(color, 0.3f);
		graphics.fill(x + 6, y + 3, x + 7, y + 5, color);
		graphics.fill(x + 8, y + 2, x + 9, y + 7, volume > 0.35f ? color : faint);
		graphics.fill(x + 10, y + 1, x + 11, y + 8, volume > 0.7f ? color : faint);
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

	/** Список — значок библиотеки и плейлистов. */
	static void list(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		int left = centerX - 6;
		int top = centerY - 5;
		for (int i = 0; i < 3; i++) {
			int y = top + i * 4;
			graphics.fill(left, y, left + 2, y + 2, color);
			graphics.fill(left + 4, y + 1, left + 12, y + 2, color);
		}
	}

	/**
	 * Крестик «очистить поле»: чётные 6 px и рисуется ровно по центру кнопки.
	 * Нечётный крестик в чётной кнопке (16 px) садился на полпикселя вправо и
	 * снизу выглядел сдвинутым.
	 */
	static void close(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		int left = centerX - 3;
		int top = centerY - 3;
		for (int i = 0; i < 6; i++) {
			graphics.fill(left + i, top + i, left + i + 1, top + i + 1, color);
			graphics.fill(left + 5 - i, top + i, left + 6 - i, top + i + 1, color);
		}
	}

	/** Сердечко — лайк/избранное. */
	static void heart(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		int left = centerX - 5;
		int top = centerY - 4;
		graphics.fill(left + 1, top, left + 4, top + 1, color);
		graphics.fill(left + 6, top, left + 9, top + 1, color);
		graphics.fill(left, top + 1, left + 10, top + 5, color);
		graphics.fill(left + 1, top + 5, left + 9, top + 6, color);
		graphics.fill(left + 2, top + 6, left + 8, top + 7, color);
		graphics.fill(left + 3, top + 7, left + 7, top + 8, color);
		graphics.fill(left + 4, top + 8, left + 6, top + 9, color);
	}

	/** Мини-карточка HUD: рамка, обложка и две строки. */
	static void card(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		int left = centerX - 6;
		int top = centerY - 4;
		graphics.fill(left, top, left + 12, top + 1, color);
		graphics.fill(left, top + 8, left + 12, top + 9, color);
		graphics.fill(left, top + 1, left + 1, top + 8, color);
		graphics.fill(left + 11, top + 1, left + 12, top + 8, color);
		graphics.fill(left + 2, top + 2, left + 5, top + 7, color);
		graphics.fill(left + 6, top + 2, left + 10, top + 3, color);
		graphics.fill(left + 6, top + 5, left + 9, top + 6, color);
	}

	/** Шеврон выпадающего списка: раскрыт — вверх, закрыт — вниз. */
	static void chevron(GuiGraphicsExtractor graphics, int centerX, int centerY, boolean up, int color) {
		for (int i = 0; i < 4; i++) {
			int y = up ? centerY + 1 - i : centerY - 2 + i;
			graphics.fill(centerX - 4 + i, y, centerX - 3 + i, y + 1, color);
			graphics.fill(centerX + 3 - i, y, centerX + 4 - i, y + 1, color);
		}
	}

	/** Палитра — три ползунка цвета. */
	static void palette(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		for (int i = 0; i < 3; i++) {
			int y = centerY - 5 + i * 4;
			graphics.fill(centerX - 5, y + 1, centerX + 5, y + 2, color);
			graphics.fill(centerX - 2 + i * 3, y, centerX - 1 + i * 3, y + 3, color);
		}
	}

	/** Два человечка — совместная прослушка. */
	static void people(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		int left = centerX - 6;
		int top = centerY - 5;
		// левый — тот, кто раздаёт: голова и плечи
		graphics.fill(left + 1, top, left + 5, top + 4, color);
		graphics.fill(left, top + 5, left + 6, top + 9, color);
		// правый — слушатель: позади и приглушённо
		int faint = Theme.alpha(color, 0.55f);
		graphics.fill(left + 7, top + 1, left + 10, top + 4, faint);
		graphics.fill(left + 6, top + 5, left + 12, top + 9, faint);
	}

	/** Стрелка вправо — вход по токену. */
	static void enter(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		graphics.fill(centerX - 5, centerY - 1, centerX + 2, centerY + 1, color);
		play(graphics, centerX + 2, centerY, 6, color);
		graphics.fill(centerX - 6, centerY - 4, centerX - 5, centerY + 4, color);
	}

	/** Ключ — доступ сервиса: токен или папка с музыкой. */
	static void key(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		int left = centerX - 6;
		int top = centerY - 4;
		// кольцо головки
		graphics.fill(left, top + 1, left + 4, top + 2, color);
		graphics.fill(left, top + 4, left + 4, top + 5, color);
		graphics.fill(left, top + 2, left + 1, top + 4, color);
		graphics.fill(left + 3, top + 2, left + 4, top + 4, color);
		// стержень и зубцы
		graphics.fill(left + 4, top + 2, left + 12, top + 3, color);
		graphics.fill(left + 6, top + 3, left + 7, top + 6, color);
		graphics.fill(left + 9, top + 3, left + 10, top + 5, color);
	}

	/** Папка — локальная музыка. */
	static void folder(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		int left = centerX - 6;
		int top = centerY - 3;
		graphics.fill(left, top, left + 5, top + 2, color);
		graphics.fill(left, top + 2, left + 12, top + 7, color);
	}

	/**
	 * Перемешать: две стрелки, которые меняются местами по диагонали.
	 * Диагонали идут ступеньками по 1 px, поэтому значок не «косит».
	 */
	static void shuffle(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		// верхняя стрелка: хвост слева, диагональ вниз и остриё справа
		graphics.fill(centerX - 5, centerY - 2, centerX - 2, centerY - 1, color);
		graphics.fill(centerX - 2, centerY - 1, centerX - 1, centerY, color);
		graphics.fill(centerX - 1, centerY, centerX, centerY + 1, color);
		graphics.fill(centerX, centerY + 1, centerX + 1, centerY + 2, color);
		graphics.fill(centerX + 1, centerY + 2, centerX + 3, centerY + 3, color);
		arrowRight(graphics, centerX + 5, centerY + 2, color);
		// нижняя — зеркально: стрелки меняются местами, а не идут рядом
		graphics.fill(centerX - 5, centerY + 2, centerX - 2, centerY + 3, color);
		graphics.fill(centerX - 2, centerY + 1, centerX - 1, centerY + 2, color);
		graphics.fill(centerX, centerY - 1, centerX + 1, centerY, color);
		graphics.fill(centerX + 1, centerY - 2, centerX + 3, centerY - 1, color);
		arrowRight(graphics, centerX + 5, centerY - 2, color);
	}

	/** Петля из двух стрелок — повтор треков. */
	static void repeat(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		// рамка петли: верх, низ и две боковины по 1 px
		graphics.fill(centerX - 2, centerY - 3, centerX + 3, centerY - 2, color);
		graphics.fill(centerX - 2, centerY + 3, centerX + 3, centerY + 4, color);
		graphics.fill(centerX + 2, centerY - 2, centerX + 3, centerY + 3, color);
		graphics.fill(centerX - 2, centerY - 2, centerX - 1, centerY + 3, color);
		// стрелки на углах: сверху вправо, снизу влево
		arrowRight(graphics, centerX + 5, centerY - 3, color);
		arrowLeft(graphics, centerX - 5, centerY + 3, color);
	}

	/** Остриё стрелки вправо: треугольник 3 px, без «рваных» краёв. */
	private static void arrowRight(GuiGraphicsExtractor graphics, int tipX, int centerY, int color) {
		graphics.fill(tipX - 2, centerY - 1, tipX, centerY, color);
		graphics.fill(tipX - 2, centerY, tipX + 1, centerY + 1, color);
		graphics.fill(tipX - 2, centerY + 1, tipX, centerY + 2, color);
	}

	/** Остриё стрелки влево — зеркало правой. */
	private static void arrowLeft(GuiGraphicsExtractor graphics, int tipX, int centerY, int color) {
		graphics.fill(tipX + 1, centerY - 1, tipX + 3, centerY, color);
		graphics.fill(tipX, centerY, tipX + 3, centerY + 1, color);
		graphics.fill(tipX + 1, centerY + 1, tipX + 3, centerY + 2, color);
	}

	/** Точка «один трек» внутри значка повтора. */
	static void dot(GuiGraphicsExtractor graphics, int centerX, int centerY, int color) {
		graphics.fill(centerX - 1, centerY - 1, centerX + 1, centerY + 1, color);
	}
}
