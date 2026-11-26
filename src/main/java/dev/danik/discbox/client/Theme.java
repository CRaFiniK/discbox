package dev.danik.discbox.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** Тёмная палитра интерфейса и общие примитивы отрисовки. */
final class Theme {
	/** Акцент — жёлтый Яндекс Музыки. */
	static final int ACCENT = 0xFFFFCC00;
	static final int ACCENT_HI = 0xFFFFDB4D;

	/**
	 * Фон панелей — непрозрачный: кнопки и вкладки перекрывают ванильный спрайт
	 * заливкой этого же цвета, и полупрозрачный фон просвечивал бы в таких местах.
	 */
	static final int BG = 0xFF141419;
	static final int BORDER = 0xFF2E2E3B;
	/** Шапка панели: сплошной цвет, чтобы вкладки не выделялись фоном. */
	static final int HEADER = 0xFF1C1C25;

	static final int BTN = 0xFF242430;
	static final int BTN_HOVER = 0xFF32323F;
	static final int TRACK = 0xFF2C2C38;

	static final int TEXT = 0xFFE9E9F1;
	static final int TEXT_DIM = 0xFF9B9BAE;
	static final int TEXT_FAINT = 0xFF666677;

	static final int ROW_HOVER = 0x14FFFFFF;
	static final int ROW_PLAYING = 0x24FFCC00;

	static final int HUD_BG = 0xD9131319;

	/** Радиус скругления по умолчанию: заметно круглые углы. */
	static final int RADIUS = 6;

	private Theme() {
	}

	/** Карточка с 1px рамкой и скруглёнными углами. */
	static void panel(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int background, int border) {
		rounded(graphics, x, y, w, h, border);
		rounded(graphics, x + 1, y + 1, w - 2, h - 2, background, RADIUS - 1);
	}

	/** Прямоугольник со скруглёнными углами. */
	static void rounded(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int color) {
		rounded(graphics, x, y, w, h, color, RADIUS);
	}

	/**
	 * Прямоугольник со скруглёнными углами заданного радиуса: каждую строку
	 * подрезаем по окружности, поэтому угол получается действительно круглым,
	 * а не просто срезанным на пиксель.
	 */
	static void rounded(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int color, int radius) {
		if (w <= 0 || h <= 0) {
			return;
		}
		int r = Math.max(0, Math.min(radius, Math.min(w, h) / 2));
		if (r == 0) {
			graphics.fill(x, y, x + w, y + h, color);
			return;
		}
		for (int row = 0; row < h; row++) {
			int inset = inset(row, h, r);
			graphics.fill(x + inset, y + row, x + w - inset, y + row + 1, color);
		}
	}

	/** Смещение внутрь на строке row: ноль вне зоны скругления. */
	private static int inset(int row, int h, int r) {
		int depth = Math.min(row, h - 1 - row);
		if (depth >= r) {
			return 0;
		}
		return r - (int) Math.round(Math.sqrt((double) r * r - (double) (r - depth) * (r - depth)));
	}

	/**
	 * Картинка со скруглёнными углами: блит и закраска углов цветом того, что
	 * лежит под ней. Без этого квадратные углы текстуры вылезают на скруглённую
	 * рамку и обложка выглядит наклеенной сверху.
	 */
	static void image(GuiGraphicsExtractor graphics, Identifier id, int x, int y, int w, int h,
			int radius, int corner) {
		graphics.blit(id, x, y, x + w, y + h, 0f, 1f, 0f, 1f);
		int r = Math.max(0, Math.min(radius, Math.min(w, h) / 2));
		for (int row = 0; row < h && r > 0; row++) {
			int inset = inset(row, h, r);
			if (inset == 0) {
				continue;
			}
			graphics.fill(x, y + row, x + inset, y + row + 1, corner);
			graphics.fill(x + w - inset, y + row, x + w, y + row + 1, corner);
		}
	}

	/** Полоса прогресса/громкости с закруглением и «бегунком». */
	static void bar(GuiGraphicsExtractor graphics, int x, int y, int w, int h, float fraction,
			int fill, int track, boolean knob) {
		float clamped = Math.max(0f, Math.min(1f, fraction));
		rounded(graphics, x, y, w, h, track);

		int filled = Math.round(w * clamped);
		if (filled > 0) {
			if (filled <= 2) {
				graphics.fill(x, y, x + filled, y + h, fill);
			} else {
				rounded(graphics, x, y, filled, h, fill);
			}
		}

		if (knob) {
			int kx = x + filled;
			rounded(graphics, kx - 3, y - 3, 7, h + 6, 0xFFFFFFFF, 3);
		}
	}

	/** Цвет с заданной прозрачностью (0..1). */
	static int alpha(int color, float factor) {
		int a = (int) (((color >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, factor)));
		return (a << 24) | (color & 0xFFFFFF);
	}
}
