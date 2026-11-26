package dev.danik.discbox.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Палитра интерфейса и общие примитивы отрисовки.
 *
 * <p>Цвета не константы, а поля: их меняет экран темы, поэтому весь мод
 * (экран, список, карточка HUD, библиотека) перекрашивается сразу. Значения
 * хранятся как RGB без альфы — прозрачность задаётся правилом поля, чтобы
 * пользователь не мог сделать панель «просвечивающей» и сломать маску кнопок.</p>
 */
final class Theme {
	/** Порядок и подписи настраиваемых цветов. */
	static final String ACCENT_KEY = "accent";
	static final String BG_KEY = "bg";
	static final String HEADER_KEY = "header";
	static final String BORDER_KEY = "border";
	static final String BUTTON_KEY = "button";
	static final String BUTTON_HOVER_KEY = "buttonHover";
	static final String TRACK_KEY = "track";
	static final String TEXT_KEY = "text";
	static final String TEXT_DIM_KEY = "textDim";
	static final String TEXT_FAINT_KEY = "textFaint";
	static final String HUD_KEY = "hudBg";

	private static final String[] NAMES = {
			ACCENT_KEY, BG_KEY, HEADER_KEY, BORDER_KEY, BUTTON_KEY, BUTTON_HOVER_KEY, TRACK_KEY,
			TEXT_KEY, TEXT_DIM_KEY, TEXT_FAINT_KEY, HUD_KEY
	};
	private static final int[] DEFAULTS = {
			0xFFCC00, 0x141419, 0x1C1C25, 0x2E2E3B, 0x242430, 0x32323F, 0x2C2C38,
			0xE9E9F1, 0x9B9BAE, 0x666677, 0x131319
	};

	private static final Map<String, Integer> VALUES = new LinkedHashMap<>();

	/** Акцент — жёлтый Яндекс Музыки (меняется в теме). */
	static int ACCENT = 0xFFFFCC00;
	static int ACCENT_HI = 0xFFFFDB4D;

	/**
	 * Фон панелей — непрозрачный: кнопки перекрывают ванильный спрайт заливкой
	 * этого же цвета, и полупрозрачный фон просвечивал бы в местах скруглений.
	 */
	static int BG = 0xFF141419;
	static int BORDER = 0xFF2E2E3B;
	/** Шапка панели: отдельный цвет для библиотеки плейлистов. */
	static int HEADER = 0xFF1C1C25;

	static int BTN = 0xFF242430;
	static int BTN_HOVER = 0xFF32323F;
	static int TRACK = 0xFF2C2C38;

	static int TEXT = 0xFFE9E9F1;
	static int TEXT_DIM = 0xFF9B9BAE;
	static int TEXT_FAINT = 0xFF666677;

	static int ROW_HOVER = 0x14FFFFFF;
	/** Подсветка играющего трека выводится из акцента, поэтому следует теме. */
	static int ROW_PLAYING = 0x24FFCC00;

	static int HUD_BG = 0xD9131319;

	/** Радиус скругления по умолчанию: заметно круглые углы. */
	static final int RADIUS = 6;

	static {
		reset();
	}

	private Theme() {
	}

	// ---------------------------------------------------------------- настройки

	static List<String> names() {
		return List.of(NAMES);
	}

	static int get(String name) {
		Integer value = VALUES.get(name);
		return value == null ? 0 : value;
	}

	static void set(String name, int rgb) {
		if (name == null || !VALUES.containsKey(name)) {
			return;
		}
		VALUES.put(name, rgb & 0xFFFFFF);
		apply();
	}

	/** Сбрасывает палитру к исходной. */
	static void reset() {
		VALUES.clear();
		for (int i = 0; i < NAMES.length; i++) {
			VALUES.put(NAMES[i], DEFAULTS[i]);
		}
		apply();
	}

	/** Подхватывает сохранённые цвета из конфига (неизвестные ключи игнорируются). */
	static void load(Map<String, Integer> saved) {
		VALUES.clear();
		for (int i = 0; i < NAMES.length; i++) {
			Integer stored = saved == null ? null : saved.get(NAMES[i]);
			VALUES.put(NAMES[i], stored == null ? DEFAULTS[i] : (stored & 0xFFFFFF));
		}
		apply();
	}

	/** Текущая палитра для сохранения в конфиг. */
	static Map<String, Integer> snapshot() {
		return new LinkedHashMap<>(VALUES);
	}

	private static void apply() {
		ACCENT = opaque(ACCENT_KEY);
		ACCENT_HI = lighten(opaque(ACCENT_KEY), 0.16f);
		BG = opaque(BG_KEY);
		HEADER = opaque(HEADER_KEY);
		BORDER = opaque(BORDER_KEY);
		BTN = opaque(BUTTON_KEY);
		BTN_HOVER = opaque(BUTTON_HOVER_KEY);
		TRACK = opaque(TRACK_KEY);
		TEXT = opaque(TEXT_KEY);
		TEXT_DIM = opaque(TEXT_DIM_KEY);
		TEXT_FAINT = opaque(TEXT_FAINT_KEY);
		HUD_BG = 0xD9000000 | (get(HUD_KEY) & 0xFFFFFF);
		ROW_PLAYING = alpha(ACCENT, 0.14f);
	}

	private static int opaque(String name) {
		return 0xFF000000 | (get(name) & 0xFFFFFF);
	}

	/** Цвет текста #RRGGBB без альфы. */
	static String hex(int rgb) {
		return String.format("#%06X", rgb & 0xFFFFFF);
	}

	/** Разбор «#RRGGBB» или «RRGGBB»; при ошибке возвращает {@code fallback}. */
	static int parseHex(String value, int fallback) {
		String text = value == null ? "" : value.trim().replace("#", "");
		if (text.length() != 6) {
			return fallback;
		}
		try {
			return Integer.parseInt(text, 16) & 0xFFFFFF;
		} catch (NumberFormatException error) {
			return fallback;
		}
	}

	/** Осветление цвета на долю 0..1 — для наведения на акцентные кнопки. */
	private static int lighten(int color, float amount) {
		float factor = Math.max(0f, Math.min(1f, amount));
		int r = (color >> 16) & 0xFF;
		int g = (color >> 8) & 0xFF;
		int b = color & 0xFF;
		r = Math.round(r + (255 - r) * factor);
		g = Math.round(g + (255 - g) * factor);
		b = Math.round(b + (255 - b) * factor);
		return 0xFF000000 | (r << 16) | (g << 8) | b;
	}

	// ---------------------------------------------------------------- примитивы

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
