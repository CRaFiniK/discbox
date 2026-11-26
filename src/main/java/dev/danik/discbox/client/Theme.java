package dev.danik.discbox.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Палитра интерфейса и общие примитивы отрисовки.
 *
 * <p>Стиль взят из ресурспака Mandala's GUI (dark mode): сине-серые кнопки с
 * трёхпиксельной светлой полосой сверху, двухпиксельной тенью снизу и контуром,
 * который на наведении становится белым; панели в светлой однопиксельной рамке
 * с тёмной внутренней гранью; поля ввода — чёрные. Акцент — индиго из узора
 * фона пака. Всё квадратное: у пака нет скруглений, и мод их тоже не рисует,
 * иначе свои кнопки выбивались бы из интерфейса игры.</p>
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
	/** Значения из пака: индиго его отделки, почти чёрные контейнеры, кнопка и её тень. */
	private static final int[] DEFAULTS = {
			0xACADD4, 0x0E1117, 0x191D26, 0x697178, 0x424751, 0x4B515E, 0x1B1F28,
			0xE9ECF2, 0xA7AFBC, 0x6F7886, 0x0E1117
	};
	/**
	 * Палитра прошлой версии: цвет, который остался равен своему старому
	 * значению, пользователь не выбирал — его заменяем на новый, а подобранный
	 * вручную оставляем как есть.
	 */
	private static final int[] LEGACY = {
			0xFFCC00, 0x141419, 0x1C1C25, 0x2E2E3B, 0x242430, 0x32323F, 0x2C2C38,
			0xE9E9F1, 0x9B9BAE, 0x666677, 0x131319
	};

	private static final Map<String, Integer> VALUES = new LinkedHashMap<>();

	/** Акцент — светлый индиго отделки контейнеров пака (меняется в теме). */
	static int ACCENT = 0xFFACADD4;

	/**
	 * Фон панелей — непрозрачный: кнопки перекрывают ванильный спрайт заливкой
	 * этого же цвета, и полупрозрачный фон просвечивал бы по краям кнопок.
	 */
	static int BG = 0xFF0E1117;
	static int BORDER = 0xFF697178;
	/** Шапка панели: цвет выпадающего списка сервисов. */
	static int HEADER = 0xFF191D26;

	static int BTN = 0xFF424751;
	static int BTN_HOVER = 0xFF4B515E;
	static int TRACK = 0xFF1B1F28;

	static int TEXT = 0xFFE9ECF2;
	static int TEXT_DIM = 0xFFA7AFBC;
	static int TEXT_FAINT = 0xFF6F7886;

	static int ROW_HOVER = 0x14FFFFFF;
	/** Подсветка играющего трека выводится из акцента, поэтому следует теме. */
	static int ROW_PLAYING = 0x24ACADD4;

	static int HUD_BG = 0xDD0E1117;

	/** Светлая полоса сверху кнопки — та же, что на спрайте пака. */
	static final int BAND = 0xFF697178;
	/** Боковые грани кнопки: темнее тела, светлее тени. */
	static final int SIDE = 0xFF333843;
	/** Тень под кнопкой — из спрайта пака. */
	static final int SHADOW = 0xFF252A36;
	/** Внешний контур: на наведении, как в паке, становится белым. */
	static final int OUTLINE = 0xFF05070C;
	static final int OUTLINE_HOVER = 0xFFE9EDF3;
	/** Контур выключенной кнопки: у пака остаётся только рамка. */
	static final int EDGE_OFF = 0xFF39404C;
	/** Текст на светлой главной кнопке — почти чёрный, из цвета фона. */
	static int ON_ACCENT = 0xFF161B25;

	/** Линия-разделитель в шапке и между блоками — приглушённый индиго пака. */
	private static final int DIVIDER = 0xFF3F4459;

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
			int value = stored == null ? DEFAULTS[i] : (stored & 0xFFFFFF);
			// старое значение по умолчанию — значит, цвет не меняли: после смены
			// стиля он должен перейти на новый, иначе у игрока останется прежняя палитра
			if (value == LEGACY[i]) {
				value = DEFAULTS[i];
			}
			VALUES.put(NAMES[i], value);
		}
		apply();
	}

	/** Текущая палитра для сохранения в конфиг. */
	static Map<String, Integer> snapshot() {
		return new LinkedHashMap<>(VALUES);
	}

	private static void apply() {
		ACCENT = opaque(ACCENT_KEY);
		BG = opaque(BG_KEY);
		HEADER = opaque(HEADER_KEY);
		BORDER = opaque(BORDER_KEY);
		BTN = opaque(BUTTON_KEY);
		BTN_HOVER = opaque(BUTTON_HOVER_KEY);
		TRACK = opaque(TRACK_KEY);
		TEXT = opaque(TEXT_KEY);
		TEXT_DIM = opaque(TEXT_DIM_KEY);
		TEXT_FAINT = opaque(TEXT_FAINT_KEY);
		HUD_BG = 0xDD000000 | (get(HUD_KEY) & 0xFFFFFF);
		ROW_PLAYING = alpha(ACCENT, 0.14f);
		ON_ACCENT = mix(BG, TEXT, 0.05f);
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

	/** Осветление цвета на долю 0..1 — верхние полосы и наведение. */
	static int lighten(int color, float amount) {
		float factor = Math.max(0f, Math.min(1f, amount));
		int r = (color >> 16) & 0xFF;
		int g = (color >> 8) & 0xFF;
		int b = color & 0xFF;
		r = Math.round(r + (255 - r) * factor);
		g = Math.round(g + (255 - g) * factor);
		b = Math.round(b + (255 - b) * factor);
		return (color & 0xFF000000) | (r << 16) | (g << 8) | b;
	}

	/** Затемнение цвета (RGB умножается, альфа сохраняется) — тени и грани. */
	static int shade(int color, float factor) {
		float f = Math.max(0f, Math.min(1f, factor));
		int r = Math.round(((color >> 16) & 0xFF) * f);
		int g = Math.round(((color >> 8) & 0xFF) * f);
		int b = Math.round((color & 0xFF) * f);
		return (color & 0xFF000000) | (r << 16) | (g << 8) | b;
	}

	/** Смесь двух цветов: 0 — {@code a}, 1 — {@code b}; альфа берётся у {@code a}. */
	static int mix(int a, int b, float amount) {
		float f = Math.max(0f, Math.min(1f, amount));
		int r = blendChannel(a, b, 16, f);
		int g = blendChannel(a, b, 8, f);
		int blue = blendChannel(a, b, 0, f);
		return (a & 0xFF000000) | (r << 16) | (g << 8) | blue;
	}

	private static int blendChannel(int a, int b, int shift, float f) {
		int from = (a >> shift) & 0xFF;
		int to = (b >> shift) & 0xFF;
		return Math.round(from + (to - from) * f);
	}

	/**
	 * Светлая плашка главной кнопки: рамка панели, подмешанная к цвету текста.
	 * Выводится из палитры, поэтому тема перекрашивает и транспорт.
	 */
	static int primaryFace() {
		return mix(BORDER, TEXT, 0.77f);
	}

	// ---------------------------------------------------------------- примитивы

	/**
	 * Панель как у пака: светлая рамка в 1 px, тёмная внутренняя грань и тело.
	 * Цвета могут быть с альфой — карточка HUD рисуется полупрозрачной.
	 */
	static void panel(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int background, int border) {
		if (w <= 0 || h <= 0) {
			return;
		}
		graphics.fill(x, y, x + w, y + h, border);
		if (w <= 2 || h <= 2) {
			return;
		}
		if (w <= 4 || h <= 4) {
			graphics.fill(x + 1, y + 1, x + w - 1, y + h - 1, background);
			return;
		}
		graphics.fill(x + 1, y + 1, x + w - 1, y + h - 1, shade(background, 0.55f));
		graphics.fill(x + 2, y + 2, x + w - 2, y + h - 2, background);
	}

	/** Утопленное поле списка: тёмное тело в рамке цвета тени. */
	static void well(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
		panel(graphics, x, y, w, h, TRACK, SHADOW);
	}

	/** Линия отделки под шапкой панели; рамку панели не задевает. */
	static void divider(GuiGraphicsExtractor graphics, int x, int y, int w) {
		graphics.fill(x + 2, y, x + w - 2, y + 1, DIVIDER);
	}

	/** Подсветка строки списка: на 1 px внутрь от краёв строки. */
	static void row(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int color) {
		graphics.fill(x + 2, y + 1, x + w - 2, y + h - 2, color);
	}

	/**
	 * Кнопка пака: сначала заливка фоном панели (перекрывает ванильный спрайт),
	 * затем внешний контур, тело, светлая полоса сверху и тень снизу — те же
	 * слои, что у спрайта widget/button.
	 */
	static void button(GuiGraphicsExtractor graphics, int x, int y, int w, int h,
			int body, int band, int shadow, int side, int outline) {
		if (w <= 0 || h <= 0) {
			return;
		}
		graphics.fill(x, y, x + w, y + h, BG);
		graphics.fill(x, y, x + w, y + h, outline);
		int innerW = w - 2;
		int innerH = h - 2;
		if (innerW <= 0 || innerH <= 0) {
			return;
		}
		int left = x + 1;
		int top = y + 1;
		graphics.fill(left, top, left + innerW, top + innerH, body);
		if (innerW > 2) {
			graphics.fill(left, top, left + 1, top + innerH, side);
			graphics.fill(left + innerW - 1, top, left + innerW, top + innerH, side);
			left++;
			innerW -= 2;
		}
		int bandH = Math.min(3, Math.max(1, innerH / 5));
		int shadowH = Math.min(2, Math.max(1, innerH / 8));
		graphics.fill(left, top, left + innerW, top + bandH, band);
		graphics.fill(left, top + innerH - shadowH, left + innerW, top + innerH, shadow);
	}

	/**
	 * Обложка в рамке пака: слот с тёмным полем, картинка внутри; без картинки —
	 * значок эквалайзера цветом {@code icon} (0 — не рисовать).
	 */
	static void cover(GuiGraphicsExtractor graphics, Identifier art, int x, int y, int size,
			int border, int field, int icon) {
		panel(graphics, x, y, size, size, field, border);
		int inset = size >= 20 ? 2 : 1;
		if (art != null) {
			graphics.blit(art, x + inset, y + inset, x + size - inset, y + size - inset, 0f, 1f, 0f, 1f);
		} else if (icon != 0) {
			Icons.equalizer(graphics, x + size / 2, y + size / 2, icon);
		}
	}

	/** Полоса прогресса/громкости: тёмная дорожка, заливка и светлая ручка. */
	static void bar(GuiGraphicsExtractor graphics, int x, int y, int w, int h, float fraction,
			int fill, int track, boolean knob) {
		float clamped = Math.max(0f, Math.min(1f, fraction));
		graphics.fill(x, y, x + w, y + h, track);

		int filled = Math.round(w * clamped);
		if (filled > 0) {
			graphics.fill(x, y, x + filled, y + h, fill);
		}

		if (knob) {
			// ручка как у слайдера пака: светлая плашка в тёмном контуре, выше полосы
			int kx = Math.max(x + 2, Math.min(x + w - 2, x + filled));
			graphics.fill(kx - 4, y - 4, kx + 3, y + h + 4, OUTLINE);
			graphics.fill(kx - 3, y - 3, kx + 2, y + h + 3, TEXT);
			graphics.fill(kx - 3, y + h, kx + 2, y + h + 3, shade(TEXT, 0.73f));
		}
	}

	/** Цвет с заданной прозрачностью (0..1). */
	static int alpha(int color, float factor) {
		int a = (int) (((color >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, factor)));
		return (a << 24) | (color & 0xFFFFFF);
	}
}
