package dev.danik.discbox.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Каркас окна в духе меню IntegrationMod: панель 616×340, сайдбар 116 px с
 * вкладками 104×22 шагом 25, пиксельные иконки 11×11 и контент справа.
 *
 * <p>Пропорции сняты с их экрана ({@code pw=616, ph=340}, вкладки от
 * {@code ox+6, oy+8}), поэтому наши окна выглядят той же семьёй, а не
 * отдельной программой поверх игры.</p>
 */
final class MenuShell {
	static final int PANEL_W = 616;
	static final int PANEL_H = 340;
	/** Ширина левой колонки и отступ вкладок внутри неё. */
	static final int SIDEBAR = 116;
	static final int TAB_X = 6;
	static final int TAB_Y = 8;
	static final int TAB_W = 104;
	static final int TAB_H = 22;
	static final int TAB_STEP = 25;
	/** Контент начинается сразу за сайдбаром, с тем же отступом, что у них. */
	static final int CONTENT_PAD = 13;

	private static final int BITS = 11;

	static final String[] ICON_LIST = {
			"...........",
			".###.###...",
			".#.#.#.#...",
			".###.###...",
			"...........",
			".###.###...",
			".#.#.#.#...",
			".###.###...",
			"...........",
			"...........",
			"..........."
	};

	static final String[] ICON_NOTE = {
			"...........",
			"....#####..",
			"....#...#..",
			"....#...#..",
			"....#...#..",
			".####...#..",
			".####...#..",
			".####......",
			"...........",
			"...........",
			"..........."
	};

	static final String[] ICON_WAVE = {
			"...........",
			"....##.....",
			"....##.....",
			"...........",
			"##..##..##.",
			"##..##..##.",
			"##..##..##.",
			"##..##..##.",
			"...........",
			"...........",
			"..........."
	};

	static final String[] ICON_GEAR = {
			"...........",
			"...#####...",
			"..#..#..#..",
			".##..#..##.",
			"..#.....#..",
			"##.......##",
			"..#.....#..",
			".##..#..##.",
			"..#..#..#..",
			"...#####...",
			"..........."
	};

	static final String[] ICON_QUEUE = {
			"...........",
			".#########.",
			".#.......#.",
			".#########.",
			"...........",
			".#########.",
			".#.......#.",
			".#########.",
			"...........",
			"...........",
			"..........."
	};

	private MenuShell() {
	}

	static int contentX(int panelX) {
		return panelX + SIDEBAR + CONTENT_PAD;
	}

	static int contentW(int panelW) {
		return panelW - SIDEBAR - CONTENT_PAD - 12;
	}

	/** Масштаб, при котором панель целиком влезает в окно, как у них. */
	static float zoom(int width, int height) {
		float fit = Math.min(width / (float) (PANEL_W + 16), height / (float) (PANEL_H + 16));
		// их размер интерфейса увеличивает панель, но за экран она не выходит
		return Math.max(0.5f, Math.min(1f, fit * IntegrationLook.scale()));
	}

	/** Индекс вкладки под курсором или -1. */
	static int tabAt(double mouseX, double mouseY, int panelX, int panelY, int count) {
		if (mouseX < panelX + TAB_X || mouseX >= panelX + TAB_X + TAB_W) {
			return -1;
		}
		for (int i = 0; i < count; i++) {
			int y = panelY + TAB_Y + i * TAB_STEP;
			if (mouseY >= y && mouseY < y + TAB_H) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * Сайдбар: подложка, вкладки и вертикальная линия от контента.
	 *
	 * <p>{@code slide} — положение выбранной вкладки в долях шага: при
	 * переключении оно плавно едет от старой вкладки к новой, а плашка акцента
	 * скользит вместе с ним. В покое оно равно номеру вкладки.</p>
	 */
	static void sidebar(GuiGraphicsExtractor graphics, Font font, int panelX, int panelY, int panelH,
			int selected, float slide, int hovered, String[] labels, String[][] icons) {
		int x = panelX + 1;
		int y = panelY + 1;
		int w = SIDEBAR - 1;
		int h = panelH - 2;
		graphics.fill(x, y, x + w, y + h, Theme.HEADER);
		graphics.fill(x + w, y, x + w + 1, y + h, Theme.EDGE);
		// тела вкладок без выделения: плашка рисуется одна, поверх них
		for (int i = 0; i < labels.length; i++) {
			tab(graphics, font, panelX + TAB_X, panelY + TAB_Y + i * TAB_STEP, labels[i], icons[i],
					false, i == hovered);
		}
		int plateY = panelY + TAB_Y + Math.round(slide * TAB_STEP);
		Theme.panel(graphics, panelX + TAB_X, plateY, TAB_W, TAB_H, Theme.BTN, Theme.ACCENT);
		graphics.fill(panelX + TAB_X + 1, plateY + 1, panelX + TAB_X + TAB_W - 1, plateY + TAB_H - 1,
				Theme.alpha(Theme.ACCENT, 0.45f));
		// содержимое выбранной вкладки — поверх плашки, чтобы буквы не тонировались
		icon(graphics, icons[selected], panelX + TAB_X + 6, panelY + TAB_Y + selected * TAB_STEP + 6,
				Theme.ACCENT);
		graphics.text(font, Text.fit(font, labels[selected], TAB_W - 30), panelX + TAB_X + 22,
				panelY + TAB_Y + selected * TAB_STEP + (TAB_H - 8) / 2, Theme.ACCENT, false);
	}

	static void tab(GuiGraphicsExtractor graphics, Font font, int x, int y, String label, String[] icon,
			boolean selected, boolean hover) {
		// как их вкладка: плашка btn в рамке line, выбранная — рамка акцента и подсветка
		int body = hover && !selected ? Theme.BTN_HOVER : Theme.BTN;
		Theme.panel(graphics, x, y, TAB_W, TAB_H, body, selected ? Theme.ACCENT : Theme.EDGE);
		if (selected) {
			graphics.fill(x + 1, y + 1, x + TAB_W - 1, y + TAB_H - 1, Theme.alpha(Theme.ACCENT, 0.45f));
		}
		int tint = selected ? Theme.ACCENT : Theme.TEXT_DIM;
		icon(graphics, icon, x + 6, y + 6, tint);
		graphics.text(font, Text.fit(font, label, TAB_W - 30), x + 22, y + (TAB_H - 8) / 2, tint, false);
	}

	/** Иконка из строк: '#' — пиксель, '.' — пусто. */
	static void icon(GuiGraphicsExtractor graphics, String[] bitmap, int x, int y, int color) {
		for (int row = 0; row < bitmap.length && row < BITS; row++) {
			String line = bitmap[row];
			for (int col = 0; col < line.length() && col < BITS; col++) {
				if (line.charAt(col) == '#') {
					graphics.fill(x + col, y + row, x + col + 1, y + row + 1, color);
				}
			}
		}
	}
}
