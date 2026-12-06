package dev.danik.discbox.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Палитра интерфейса и общие примитивы отрисовки.
 *
 * <p>Форма элементов — из ресурспака Mandala's GUI: плоские кнопки в
 * однопиксельной рамке, которая на наведении становится акцентной; панели в
 * светлой однопиксельной рамке с тёмной внутренней гранью; поля ввода — чёрные.
 * Всё квадратное: у пака нет скруглений, и мод их тоже не рисует, иначе свои
 * кнопки выбивались бы из интерфейса игры. Готовые палитры — тёмная, светлая
 * и GTA — взяты из тем мода IntegrationMod.</p>
 *
 * <p>Настраиваются только пять цветов — акцент, фон панелей, кнопки, текст и
 * карточка HUD. Остальные (шапка, рамка, дорожки, второстепенный текст, фаски)
 * выводятся из них по правилам: так тема остаётся цельной даже после
 * произвольного фона, а светлая получается из тех же правил, что и тёмная.</p>
 */
final class Theme {
	/** Порядок и подписи настраиваемых цветов. */
	static final String ACCENT_KEY = "accent";
	static final String BG_KEY = "bg";
	static final String BUTTON_KEY = "button";
	static final String TEXT_KEY = "text";
	static final String HUD_KEY = "hudBg";

	private static final String[] NAMES = {ACCENT_KEY, BG_KEY, BUTTON_KEY, TEXT_KEY, HUD_KEY};

	/**
	 * Четыре готовые темы IntegrationMod — ровно их палитры и их порядок:
	 * «Фенни», «Графит», «Снег», «Туман». Пять значений: акцент, фон, кнопка,
	 * текст и подложка карточки HUD; остальные оттенки выводятся правилами.
	 */
	private static final int[] FENNI = {0x4FC3F7, 0x161A22, 0x222935, 0xEEF6FD, 0x0F1319};
	private static final int[] GRAPHITE = {0x8AB4F8, 0x18181A, 0x27272B, 0xF2F2F0, 0x111113};
	private static final int[] SNOW = {0x1477B8, 0xF6F9FC, 0xD3DDE8, 0x0F1B2A, 0xF0F4F9};
	private static final int[] MIST = {0x156A9F, 0xE4EBF2, 0xBCCADA, 0x0E1A29, 0xE7EEF5};
	private static final String[] PRESET_IDS = {"fenni", "graphite", "snow", "mist"};
	private static final int[][] PRESETS = {FENNI, GRAPHITE, SNOW, MIST};

	/** Прежние палитры: при загрузке переезжают на ближайший новый пресет. */
	private static final int[] LEGACY_INDIGO = {0x6366F1, 0x0B1120, 0x1F2B47, 0xE8ECF6, 0x101828};
	private static final int[] LEGACY_LIGHT_VALUES = {0x4F46E5, 0xEEF1F9, 0x57617A, 0x0E1729, 0xFFFFFF};
	private static final int[] LEGACY_GTA_VALUES = {0xFFB2C6, 0x111114, 0x2A2233, 0xFFF6F8, 0x15151F};
	/** Прежняя тёмная палитра: значения по умолчанию прошлых версий. */
	private static final int[] LEGACY_DARK = {0xACADD4, 0x0E1117, 0x424751, 0xE9ECF2, 0x0E1117};
	/**
	 * Палитра прошлой версии: цвет, который остался равен своему старому
	 * значению, пользователь не выбирал — его заменяем на новый, а подобранный
	 * вручную оставляем как есть.
	 */
	private static final int[] LEGACY = {0xFFCC00, 0x141419, 0x242430, 0xE9E9F1, 0x131319};
	/**
	 * Светлые палитры прошлых версий: сначала почти белая, потом серо-бумажная.
	 * Их не подбирали руками — цвета задал пресет, поэтому при загрузке такие
	 * значения переезжают на текущую светлую.
	 */
	private static final int[][] LEGACY_LIGHT = {
			{0x4E5FB4, 0xF3F5F9, 0xDCE1EA, 0x1D2230, 0xF3F5F9},
			{0x44519B, 0xC6C6C6, 0xC9C9C9, 0x2E2E2E, 0xD2D2D2},
			{0x44519B, 0xC6C6C6, 0x6F6F6F, 0x3F3F3F, 0xC6C6C6},
	};
	/** Куда переезжает каждая из старых палитр: {старая, новая}. */
	private static final int[][][] LEGACY_WAYS = {
			{LEGACY_DARK, FENNI}, {LEGACY_INDIGO, FENNI}, {LEGACY, FENNI},
			{LEGACY_LIGHT_VALUES, SNOW}, {LEGACY_GTA_VALUES, GRAPHITE},
			{LEGACY_LIGHT[0], SNOW}, {LEGACY_LIGHT[1], SNOW}, {LEGACY_LIGHT[2], SNOW},
	};

	private static final Map<String, Integer> VALUES = new LinkedHashMap<>();
	/** Свои цвета: к ним плеер вернётся, когда IntegrationMod выключен. */
	private static final Map<String, Integer> OWN = new LinkedHashMap<>();
	/** На экране чужая палитра — в конфиг она не попадает. */
	private static boolean foreign;
	/** Идентификатор выбранного пресета или {@code null}, если цвета свои. */
	private static String presetId;

	/** Акцент — индиго отделки пака (меняется в теме). */
	static int ACCENT;
	/**
	 * Фон панелей — непрозрачный: кнопки перекрывают ванильный спрайт заливкой
	 * этого же цвета, и полупрозрачный фон просвечивал бы по краям кнопок.
	 */
	static int BG;
	static int BORDER;
	/** Шапка панели: цвет выпадающего списка сервисов. */
	static int HEADER;
	/**
	 * Заголовок экрана: в тёмной теме акцент, в светлой — мягкий серый, выведенный
	 * из фона: насыщенный индиго на сером камне читается как наклейка, а почти
	 * чёрный слишком тяжёл.
	 */
	static int TITLE;

	static int BTN;
	static int BTN_HOVER;
	static int TRACK;

	static int TEXT;
	static int TEXT_DIM;
	static int TEXT_FAINT;
	/** Приглушённый текст внутри списка: на утопленном поле FAINT теряется. */
	static int TEXT_WELL;
	/** Подпись выключенной главной кнопки: только у неё остаётся плашка. */
	static int DISABLED_TEXT;

	/** Ручка слайдера: в светлой теме — плашка кнопки в чёрной рамке, как у ванильной. */
	static int KNOB;
	static int KNOB_BAND;
	static int KNOB_SHADOW;
	static int KNOB_EDGE;

	static int ROW_HOVER;
	/** Подсветка играющего трека выводится из акцента, поэтому следует теме. */
	static int ROW_PLAYING;

	static int HUD_BG;

	/** Внешний контур: на наведении, как в паке, становится контрастным. */
	static int OUTLINE;
	static int OUTLINE_HOVER;
	/** Контур выключенной кнопки: у пака остаётся только рамка. */
	static int EDGE_OFF;
	/** Текст на главной кнопке — противоположный её плашке. */
	static int ON_ACCENT;
	/** Подпись и значки обычной кнопки: в светлой теме кнопка ванильно-тёмная. */
	static int ON_BUTTON;
	/** Приглушённый значок на кнопке — например, когда HUD скрыт. */
	static int ON_BUTTON_DIM;
	/** Акцентный значок на тёмном теле кнопки: в светлой теме акцент светлее. */
	static int ON_BUTTON_ACCENT;

	/** Рамка вкладок и кнопок — заметнее обычной, как их line. */
	static int EDGE;
	/** Линия-разделитель в шапке и между блоками. */
	static int DIVIDER;
	/** Рамка утопленного поля списка. */
	static int WELL_EDGE;
	/** Светлая тема: фон панели ярче чёрного, правила вывода это учитывают. */
	static boolean LIGHT;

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
		// подобрали вручную — это уже не готовый пресет
		presetId = null;
		if (foreign) {
			// правка поверх чужой палитры — это снова свой цвет, его и сохраняем
			OWN.put(name, rgb & 0xFFFFFF);
		}
		apply();
	}

	/** Сбрасывает палитру к пресету по умолчанию — «Фенни», как в их настройках. */
	static void reset() {
		usePreset(PRESET_IDS[0]);
	}

	/** Идентификаторы готовых тем в их порядке. */
	static List<String> presets() {
		return List.of(PRESET_IDS);
	}

	/** Выбранный пресет или {@code null}, если цвета подобраны вручную. */
	static String presetId() {
		return presetId;
	}

	/** Цвета пресета без применения: акцент, фон, кнопка, текст, карточка HUD. */
	static int[] presetColors(String id) {
		int index = indexOfPreset(id);
		return PRESETS[index < 0 ? 0 : index].clone();
	}

	/** Готовая тема IntegrationMod целиком. */
	static void usePreset(String id) {
		int index = indexOfPreset(id);
		if (index < 0) {
			return;
		}
		foreign = false;
		applyValues(PRESETS[index]);
		presetId = PRESET_IDS[index];
	}

	private static int indexOfPreset(String id) {
		for (int i = 0; i < PRESET_IDS.length; i++) {
			if (PRESET_IDS[i].equals(id)) {
				return i;
			}
		}
		return -1;
	}

	/** Палитра IntegrationMod: акцент, фон, кнопка, текст и подложка карточки. */
	static void adopt(int accent, int bg, int button, int text, int hud) {
		if (!foreign) {
			OWN.clear();
			OWN.putAll(VALUES);
		}
		foreign = true;
		presetId = null;
		applyValues(new int[]{accent & 0xFFFFFF, bg & 0xFFFFFF, button & 0xFFFFFF,
				text & 0xFFFFFF, hud & 0xFFFFFF});
	}

	private static void applyValues(int[] values) {
		VALUES.clear();
		for (int i = 0; i < NAMES.length; i++) {
			VALUES.put(NAMES[i], values[i]);
		}
		apply();
		if (!foreign) {
			OWN.clear();
			OWN.putAll(VALUES);
		}
	}

	/** Подхватывает сохранённые цвета из конфига (неизвестные ключи игнорируются). */
	static void load(Map<String, Integer> saved) {
		foreign = false;
		VALUES.clear();
		for (int i = 0; i < NAMES.length; i++) {
			Integer stored = saved == null ? null : saved.get(NAMES[i]);
			int value = stored == null ? FENNI[i] : (stored & 0xFFFFFF);
			VALUES.put(NAMES[i], migrated(i, value));
		}
		apply();
		presetId = detectPreset();
	}

	/**
	 * Цвет, совпавший со старым значением, пользователь не выбирал: он уходит на
	 * соответствующий цвет нового пресета. Подобранный вручную остаётся как есть.
	 */
	private static int migrated(int index, int value) {
		for (int[][] way : LEGACY_WAYS) {
			if (value == way[0][index]) {
				return way[1][index];
			}
		}
		return value;
	}

	/** Совпадают ли текущие цвета с одним из пресетов; иначе {@code null}. */
	private static String detectPreset() {
		for (int preset = 0; preset < PRESETS.length; preset++) {
			if (samePalette(PRESETS[preset])) {
				return PRESET_IDS[preset];
			}
		}
		return null;
	}

	private static boolean samePalette(int[] palette) {
		for (int i = 0; i < NAMES.length; i++) {
			if (get(NAMES[i]) != palette[i]) {
				return false;
			}
		}
		return true;
	}

	/** Текущая палитра для сохранения в конфиг. */
	static Map<String, Integer> snapshot() {
		// чужая палитра — только для показа: в discbox.json уходят свои цвета
		return new LinkedHashMap<>(foreign ? OWN : VALUES);
	}

	static boolean light() {
		return LIGHT;
	}

	/**
	 * Тень под текстом на панелях: в тёмной теме она держит буквы на фоне,
	 * в светлой — только грязнит, поэтому надписи идут без неё, как заголовки
	 * ванильных контейнеров.
	 */
	static boolean shadow() {
		return !LIGHT;
	}

	/**
	 * Второстепенный текст на панели: в светлой теме он идёт тем же цветом,
	 * что и название мода в шапке, — серые подписи там читались хуже.
	 */
	static int caption(int color) {
		return LIGHT ? TITLE : color;
	}

	private static void apply() {
		ACCENT = opaque(ACCENT_KEY);
		BG = opaque(BG_KEY);
		BTN = opaque(BUTTON_KEY);
		TEXT = opaque(TEXT_KEY);
		HUD_BG = 0xDD000000 | (get(HUD_KEY) & 0xFFFFFF);
		// яркость фона решает, в какую сторону выводить остальные цвета
		LIGHT = brightness(BG) > 0.6f;

		// в светлой теме шапка и списки на шаг темнее панели, без синевы
		HEADER = mix(BG, TEXT, LIGHT ? 0.08f : 0.06f);
		// поле списка в светлой теме темнее панели: светлое на светлом читалось
		// как «ничего», и утопленность поля терялась
		TRACK = mix(BG, TEXT, LIGHT ? 0.18f : 0.055f);
		// рамка тонкая и в тёмной, и в светлой теме: как line2 у IntegrationMod
		BORDER = mix(BG, TEXT, LIGHT ? 0.22f : 0.14f);
		EDGE = mix(BG, TEXT, LIGHT ? 0.34f : 0.24f);
		// в светлой теме приглушённый текст держим ближе к основному: серая
		// подложка съедает половину контраста и подписи пропадали совсем
		TEXT_DIM = mix(TEXT, BG, LIGHT ? 0.20f : 0.32f);
		TEXT_FAINT = mix(TEXT, BG, LIGHT ? 0.30f : 0.50f);
		// #A0A0A0 — текст выключенной ванильной кнопки: плашка главной в светлой
		// теме тёмная, и серый на ней читается. Остальные выключенные кнопки —
		// только серая рамка, им хватает TEXT_FAINT
		DISABLED_TEXT = LIGHT ? 0xFFA0A0A0 : TEXT_FAINT;
		TEXT_WELL = LIGHT ? TEXT_DIM : TEXT_FAINT;
		TITLE = LIGHT ? mix(TEXT, BG, 0.22f) : ACCENT;

		// наведение подмешивает акцент, а не просто осветляет тело: в светлой
		// теме шаг осветления был почти не виден. Небольшой сдвиг к чёрному
		// (в тёмной теме — к белому) гарантирует подсветку и там, где акцент
		// совпал с телом кнопки
		BTN_HOVER = mix(mix(BTN, ACCENT, LIGHT ? 0.18f : 0.22f), LIGHT ? 0x000000 : 0xFFFFFF, 0.06f);
		OUTLINE = BORDER;
		OUTLINE_HOVER = ACCENT;
		EDGE_OFF = mix(BG, BORDER, 0.55f);
		// ручка слайдера повторяет ванильный slider_handle: тело #6D, светлая грань
		// сверху, чёрная рамка — это ровно цвета кнопки; в тёмной теме прежняя плашка
		// ручки ползунков — акцентные квадраты, как у них
		KNOB = ACCENT;
		KNOB_BAND = ACCENT;
		KNOB_SHADOW = ACCENT;
		KNOB_EDGE = ACCENT;

		// в светлой теме линия под шапкой — нейтральная канавка, как у ванильных окон:
		// индиговая полоса рядом с чёрными рамками выглядела чужой
		DIVIDER = EDGE;
		WELL_EDGE = BORDER;
		ROW_HOVER = alpha(TEXT, LIGHT ? 0.10f : 0.08f);
		ROW_PLAYING = alpha(ACCENT, 0.14f);
		// подписи выводим от яркости той плашки, на которой они лежат: у «Снега»
		// кнопка почти белая, и белый текст на ней пропадал
		boolean lightAccent = brightness(ACCENT) > 0.62f;
		ON_ACCENT = lightAccent ? mix(BG, 0x000000, 0.2f) : 0xFFFFFFFF;
		boolean lightButton = brightness(BTN) > 0.6f;
		// подпись выбираем по контрасту с телом кнопки: у светлых кнопок («Снег»,
		// «Туман», чужие светлые палитры) белая подпись сливалась с ним
		ON_BUTTON = contrast(TEXT, BTN) >= contrast(0xFFFFFF, BTN) ? TEXT : 0xFFFFFFFF;
		ON_BUTTON_DIM = mix(ON_BUTTON, BTN, 0.45f);
		// акцент на светлой кнопке темним, на тёмной оставляем как есть
		ON_BUTTON_ACCENT = lightButton ? shade(ACCENT, 0.78f) : ACCENT;
	}

	private static int opaque(String name) {
		return 0xFF000000 | (get(name) & 0xFFFFFF);
	}

	/** Контраст двух цветов по WCAG: по нему выбирается подпись на теле кнопки. */
	private static float contrast(int a, int b) {
		float first = luminance(a);
		float second = luminance(b);
		return (Math.max(first, second) + 0.05f) / (Math.min(first, second) + 0.05f);
	}

	/**
	 * Цвет, различимый на фоне: если контраста мало (счётчик на светлой теме),
	 * берётся основной текст палитры.
	 */
	static int readable(int color, int background) {
		return contrast(color, background) >= 3f ? color : TEXT;
	}

	private static float luminance(int color) {
		return 0.2126f * linear(color >> 16) + 0.7152f * linear(color >> 8) + 0.0722f * linear(color);
	}

	private static float linear(int channel) {
		float value = (channel & 0xFF) / 255f;
		return value <= 0.03928f ? value / 12.92f : (float) Math.pow((value + 0.055f) / 1.055f, 2.4f);
	}

	/** Яркость 0..1 по каналам — по ней решается, светлая тема или тёмная. */
	private static float brightness(int color) {
		float r = ((color >> 16) & 0xFF) / 255f;
		float g = ((color >> 8) & 0xFF) / 255f;
		float b = (color & 0xFF) / 255f;
		return 0.299f * r + 0.587f * g + 0.114f * b;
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
		return ACCENT;
	}

	// ---------------------------------------------------------------- примитивы

	/**
	 * Панель как у пака: рамка в 1 px, внутренняя грань и тело. В светлой теме
	 * грань ванильная — светлая сверху и слева, тень снизу и справа.
	 * Цвета могут быть с альфой — карточка HUD рисуется полупрозрачной.
	 */
	static void panel(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int background, int border) {
		panel(graphics, x, y, w, h, background, border, false);
	}

	/** Утопленное поле списка: фаска вывернута, как у ванильного слота. */
	static void well(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
		well(graphics, x, y, w, h, 1f);
	}

	/** Утопленное поле с прозрачностью: текст вместо списка проявляется плавно. */
	static void well(GuiGraphicsExtractor graphics, int x, int y, int w, int h, float alpha) {
		panel(graphics, x, y, w, h, alpha(TRACK, alpha), alpha(WELL_EDGE, alpha), true);
	}

	/**
	 * Контур поля ввода для светлой темы. Ванильный спрайт поля чёрный с серой
	 * окантовкой, и обводить его по краю нельзя: рамка съедала и окантовку, и
	 * белую подсветку фокуса, поле становилось чёрным прямоугольником. Поэтому
	 * контур идёт на 1 px снаружи — как у панелей, и только пока поле не в фокусе:
	 * в фокусе ваниль сама рисует белую рамку.
	 */
	static void fieldFrame(GuiGraphicsExtractor graphics, int x, int y, int w, int h, boolean focused) {
		if (!LIGHT || focused || w <= 0 || h <= 0) {
			return;
		}
		int color = OUTLINE;
		graphics.fill(x - 1, y - 1, x + w + 1, y, color);
		graphics.fill(x - 1, y + h, x + w + 1, y + h + 1, color);
		graphics.fill(x - 1, y, x, y + h, color);
		graphics.fill(x + w, y, x + w + 1, y + h, color);
	}

	private static void panel(GuiGraphicsExtractor graphics, int x, int y, int w, int h,
			int background, int border, boolean inset) {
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
		// как в IntegrationMod: ровная рамка в 1 px и плоское тело, без фаск
		graphics.fill(x + 1, y + 1, x + w - 1, y + h - 1, background);
	}

	/** Линия отделки под шапкой панели; рамку панели не задевает. */
	static void divider(GuiGraphicsExtractor graphics, int x, int y, int w) {
		graphics.fill(x, y, x + w, y + 1, DIVIDER);
	}

	/** Подсветка строки списка: на 1 px внутрь от краёв строки. */
	static void row(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int color) {
		graphics.fill(x, y, x + w, y + h, color);
	}

	/**
	 * Обложка в рамке пака: слот с полем, картинка внутри; без картинки —
	 * значок эквалайзера цветом {@code icon} (0 — не рисовать).
	 */
	static void cover(GuiGraphicsExtractor graphics, Identifier art, int x, int y, int size,
			int border, int field, int icon) {
		cover(graphics, art, x, y, size, border, field, icon, 0xFFFFFFFF);
	}

	/**
	 * То же, но картинку можно притушить вместе с карточкой: у обычного blit нет
	 * цвета, поэтому обложка в HUD висела непрозрачной, а потом пропадала рывком.
	 * Параметр tint — цвет с альфой, он умножается на текстуру.
	 */
	static void cover(GuiGraphicsExtractor graphics, Identifier art, int x, int y, int size,
			int border, int field, int icon, int tint) {
		panel(graphics, x, y, size, size, field, border);
		int inset = size >= 20 ? 2 : 1;
		if (art != null) {
			// ширина текстуры равна стороне картинки, поэтому u/v остаются ровно 0..1
			int side = size - inset * 2;
			graphics.blit(RenderPipelines.GUI_TEXTURED, art, x + inset, y + inset, 0f, 0f,
					side, side, side, side, tint);
		} else if (icon != 0) {
			Icons.equalizer(graphics, x + size / 2, y + size / 2, icon);
		}
	}

	/** Полоса прогресса/громкости: дорожка, заливка и светлая ручка. */
	static void bar(GuiGraphicsExtractor graphics, int x, int y, int w, int h, float fraction,
			int fill, int track, boolean knob) {
		float clamped = Math.max(0f, Math.min(1f, fraction));
		graphics.fill(x, y, x + w, y + h, track);

		int filled = Math.round(w * clamped);
		if (filled > 0) {
			graphics.fill(x, y, x + filled, y + h, fill);
		}

		if (knob) {
			// ручка-квадрат в цвете акцента, как у их ползунков
			int kx = Math.max(x + 2, Math.min(x + w - 2, x + filled));
			graphics.fill(kx - 2, y - 3, kx + 3, y + h + 3, fill);
		}
	}

	/** Вертикальный бегунок слайдера: в светлой теме тоже плашка в чёрной рамке. */
	static void marker(GuiGraphicsExtractor graphics, int centerX, int top, int bottom, int face) {
		graphics.fill(centerX - 1, top, centerX + 2, bottom, face);
	}

	/** Цвет с заданной прозрачностью (0..1). */
	static int alpha(int color, float factor) {
		int a = (int) (((color >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, factor)));
		return (a << 24) | (color & 0xFFFFFF);
	}
}
