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
 * <p>Форма элементов — из ресурспака Mandala's GUI: кнопки с трёхпиксельной
 * светлой полосой сверху, двухпиксельной тенью снизу и контуром, который на
 * наведении становится белым; панели в светлой однопиксельной рамке с тёмной
 * внутренней гранью; поля ввода — чёрные. Всё квадратное: у пака нет
 * скруглений, и мод их тоже не рисует, иначе свои кнопки выбивались бы из
 * интерфейса игры. Готовые палитры — тёмная, светлая и GTA — взяты из тем
 * мода IntegrationMod.</p>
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
	 * Тёмная — тёмная тема IntegrationMod: индиго на сине-чёрном, кнопки на шаг
	 * светлее фона, почти белый текст.
	 */
	private static final int[] DARK_VALUES = {0x6366F1, 0x0B1120, 0x1F2B47, 0xE8ECF6, 0x101828};
	/**
	 * Светлая — светлая тема IntegrationMod: насыщенный индиго на почти белом.
	 * Кнопка тёмно-серая: палитра выводит подпись кнопки из фона, поэтому почти
	 * белая кнопка дала бы нечитаемую белую подпись.
	 */
	private static final int[] LIGHT_VALUES = {0x4F46E5, 0xEEF1F9, 0x57617A, 0x0E1729, 0xFFFFFF};
	/** GTA — третья тема IntegrationMod: розовый акцент на тёмно-сливовом фоне. */
	private static final int[] GTA_VALUES = {0xFFB2C6, 0x111114, 0x2A2233, 0xFFF6F8, 0x15151F};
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

	private static final Map<String, Integer> VALUES = new LinkedHashMap<>();
	/** Свои цвета: к ним плеер вернётся, когда IntegrationMod выключен. */
	private static final Map<String, Integer> OWN = new LinkedHashMap<>();
	/** На экране чужая палитра — в конфиг она не попадает. */
	private static boolean foreign;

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

	/** Светлая полоса сверху кнопки — та же, что на спрайте пака. */
	static int BAND;
	/** Боковые грани кнопки: темнее тела, светлее тени. */
	static int SIDE;
	/** Тень под кнопкой — из спрайта пака. */
	static int SHADOW;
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
		if (foreign) {
			// правка поверх чужой палитры — это снова свой цвет, его и сохраняем
			OWN.put(name, rgb & 0xFFFFFF);
		}
		apply();
	}

	/** Сбрасывает палитру к исходной тёмной. */
	static void reset() {
		foreign = false;
		applyValues(DARK_VALUES);
	}

	/** Готовая палитра целиком: тёмная или светлая. */
	static void preset(boolean light) {
		foreign = false;
		applyValues(light ? LIGHT_VALUES : DARK_VALUES);
	}

	/** Палитра IntegrationMod: акцент, фон, кнопка, текст и подложка карточки. */
	static void adopt(int accent, int bg, int button, int text, int hud) {
		if (!foreign) {
			OWN.clear();
			OWN.putAll(VALUES);
		}
		foreign = true;
		applyValues(new int[]{accent & 0xFFFFFF, bg & 0xFFFFFF, button & 0xFFFFFF,
				text & 0xFFFFFF, hud & 0xFFFFFF});
	}

	/** Готовая палитра GTA. */
	static void gta() {
		foreign = false;
		applyValues(GTA_VALUES);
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
			int value = stored == null ? DARK_VALUES[i] : (stored & 0xFFFFFF);
			// старое значение по умолчанию — значит, цвет не меняли: после смены
			// стиля он должен перейти на новый, иначе у игрока останется прежняя палитра
			if (value == LEGACY[i] || value == LEGACY_DARK[i]) {
				value = DARK_VALUES[i];
			} else {
				for (int[] preset : LEGACY_LIGHT) {
					if (value == preset[i]) {
						value = LIGHT_VALUES[i];
						break;
					}
				}
			}
			VALUES.put(NAMES[i], value);
		}
		apply();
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
		BORDER = LIGHT ? 0xFF000000 : mix(BG, TEXT, 0.42f);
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

		// светлая кнопка повторяет спрайт widget/button: тело #6F6F6F, грань
		// сверху #AAAAAA, тень снизу #565656 и чёрная рамка; на наведении рамка
		// белеет, а тело светлеет на пару шагов — ровно как button_highlighted
		BTN_HOVER = lighten(BTN, LIGHT ? 0.04f : 0.07f);
		BAND = lighten(BTN, LIGHT ? 0.41f : 0.20f);
		SIDE = shade(BTN, LIGHT ? 0.78f : 0.80f);
		SHADOW = LIGHT ? shade(BTN, 0.78f) : shade(BTN, 0.57f);
		OUTLINE = LIGHT ? 0xFF000000 : shade(BG, 0.55f);
		OUTLINE_HOVER = LIGHT ? 0xFFFFFFFF : lighten(BG, 0.93f);
		EDGE_OFF = mix(BG, BORDER, 0.55f);
		// ручка слайдера повторяет ванильный slider_handle: тело #6D, светлая грань
		// сверху, чёрная рамка — это ровно цвета кнопки; в тёмной теме прежняя плашка
		KNOB = LIGHT ? BTN : TEXT;
		KNOB_BAND = LIGHT ? BAND : TEXT;
		KNOB_SHADOW = LIGHT ? SHADOW : shade(TEXT, 0.73f);
		KNOB_EDGE = OUTLINE;

		// в светлой теме линия под шапкой — нейтральная канавка, как у ванильных окон:
		// индиговая полоса рядом с чёрными рамками выглядела чужой
		DIVIDER = LIGHT ? mix(BG, TEXT, 0.28f) : mix(BG, ACCENT, 0.35f);
		WELL_EDGE = LIGHT ? mix(TRACK, BORDER, 0.55f) : SHADOW;
		ROW_HOVER = alpha(TEXT, LIGHT ? 0.10f : 0.08f);
		ROW_PLAYING = alpha(ACCENT, 0.14f);
		// значок главной кнопки в светлой теме — белый, как у соседних кнопок:
		// серый #BF на тёмной плашке выглядел бледнее их
		ON_ACCENT = LIGHT ? 0xFFFFFFFF : mix(BG, TEXT, 0.05f);
		ON_BUTTON = LIGHT ? 0xFFFFFFFF : TEXT;
		ON_BUTTON_DIM = mix(ON_BUTTON, BTN, 0.45f);
		// тёмно-синий акцент на тёмном теле светлой кнопки не читался
		ON_BUTTON_ACCENT = LIGHT ? lighten(ACCENT, 0.60f) : ACCENT;
	}

	private static int opaque(String name) {
		return 0xFF000000 | (get(name) & 0xFFFFFF);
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
		return mix(BORDER, TEXT, 0.77f);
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
		if (LIGHT) {
			// ванильное окно: белая грань сверху-слева и тень снизу-справа,
			// у утопленного поля — наоборот, как у слота в инвентаре
			int light = lighten(background, 0.85f);
			int dark = shade(background, 0.42f);
			graphics.fill(x + 1, y + 1, x + w - 1, y + h - 1, inset ? light : dark);
			int topLeft = inset ? dark : light;
			graphics.fill(x + 1, y + 1, x + w - 1, y + 2, topLeft);
			graphics.fill(x + 1, y + 1, x + 2, y + h - 1, topLeft);
			graphics.fill(x + 2, y + 2, x + w - 2, y + h - 2, background);
			return;
		}
		// внутренняя грань: в тёмной теме — заметная тень пака
		graphics.fill(x + 1, y + 1, x + w - 1, y + h - 1, shade(background, 0.55f));
		graphics.fill(x + 2, y + 2, x + w - 2, y + h - 2, background);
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
			// ручка как у ванильного слайдера: плашка в чёрной рамке, выше полосы
			int kx = Math.max(x + 2, Math.min(x + w - 2, x + filled));
			graphics.fill(kx - 4, y - 4, kx + 3, y + h + 4, KNOB_EDGE);
			graphics.fill(kx - 3, y - 3, kx + 2, y + h + 3, KNOB);
			graphics.fill(kx - 3, y - 3, kx + 2, y - 2, KNOB_BAND);
			graphics.fill(kx - 3, y + h, kx + 2, y + h + 3, KNOB_SHADOW);
		}
	}

	/** Вертикальный бегунок слайдера: в светлой теме тоже плашка в чёрной рамке. */
	static void marker(GuiGraphicsExtractor graphics, int centerX, int top, int bottom, int face) {
		if (!LIGHT) {
			graphics.fill(centerX - 1, top, centerX + 2, bottom, face);
			return;
		}
		graphics.fill(centerX - 2, top, centerX + 3, bottom, KNOB_EDGE);
		graphics.fill(centerX - 1, top + 1, centerX + 2, bottom - 1, face);
		graphics.fill(centerX - 1, top + 1, centerX + 2, top + 2, KNOB_BAND);
	}

	/** Цвет с заданной прозрачностью (0..1). */
	static int alpha(int color, float factor) {
		int a = (int) (((color >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, factor)));
		return (a << 24) | (color & 0xFFFFFF);
	}
}
