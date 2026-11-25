package dev.danik.discbox.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Тёмная палитра интерфейса и общие примитивы отрисовки. */
final class Theme {
	/** Акцент — жёлтый Яндекс Музыки. */
	static final int ACCENT = 0xFFFFCC00;
	static final int ACCENT_HI = 0xFFFFDB4D;

	static final int BG = 0xF0141419;
	static final int BORDER = 0xFF2E2E3B;
	static final int HEADER_TOP = 0xFF22222C;
	static final int HEADER_BOTTOM = 0xFF181820;

	static final int BTN = 0xFF242430;
	static final int BTN_HOVER = 0xFF32323F;
	static final int TRACK = 0xFF2C2C38;

	static final int TEXT = 0xFFE9E9F1;
	static final int TEXT_DIM = 0xFF9B9BAE;
	static final int TEXT_FAINT = 0xFF666677;

	static final int ROW_HOVER = 0x14FFFFFF;
	static final int ROW_PLAYING = 0x24FFCC00;

	static final int HUD_BG = 0xD9131319;

	private Theme() {
	}

	/** Карточка с 1px рамкой и скруглёнными углами. */
	static void panel(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int background, int border) {
		graphics.fill(x + 2, y, x + w - 2, y + h, border);
		graphics.fill(x, y + 2, x + w, y + h - 2, border);
		graphics.fill(x + 1, y + 1, x + w - 1, y + h - 1, background);
	}

	/** Прямоугольник со срезанными на 1px углами. */
	static void rounded(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int color) {
		if (w <= 0 || h <= 0) {
			return;
		}
		if (w <= 2 || h <= 2) {
			graphics.fill(x, y, x + w, y + h, color);
			return;
		}
		graphics.fill(x + 1, y, x + w - 1, y + h, color);
		graphics.fill(x, y + 1, x + w, y + h - 1, color);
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
			rounded(graphics, kx - 3, y - 3, 6, h + 6, 0xFFFFFFFF);
		}
	}

	/** Цвет с заданной прозрачностью (0..1). */
	static int alpha(int color, float factor) {
		int a = (int) (((color >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, factor)));
		return (a << 24) | (color & 0xFFFFFF);
	}
}
