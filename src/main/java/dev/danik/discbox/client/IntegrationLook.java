package dev.danik.discbox.client;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;

/**
 * Палитра и масштаб IntegrationMod: когда он запущен рядом, плеер берёт их
 * напрямую, а не подбирает похожие цвета по имени темы.
 *
 * <p>Публичного API у мода нет, поэтому читаем его же статику отражением:
 * {@code ModMenu.theme} (имя), {@code ModMenu.THEMES} (запись с 15 цветами) и
 * {@code ModMenu.uiSize} (проценты интерфейса). Из записи берём пять опорных
 * цветов — акцент, фон, кнопку, текст и подложку карточки, — остальное наша
 * палитра выводит сама, как и для своих пресетов.</p>
 *
 * <p>Если поля переименуют, интеграция молча отключается и остаются наши
 * цвета: игра не падает.</p>
 */
public final class IntegrationLook {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	private static final String MOD_ID = "integrationmod";
	private static final String MENU = "com.fennecdevteam.integrationmod.ModMenu";
	/** Пять их цветов в порядке наших опорных: акцент, фон, кнопка, текст, карточка. */
	private static final String[] COLOR_KEYS = {"a", "bg", "btn", "i", "s2"};
	/** Идентификатор нашей вкладки в их меню: им же помечен выбранный раздел. */
	public static final String MUSIC_TAB = "discbox.music";

	private static boolean failed;
	/** Применился ли наш миксин: null — ещё не проверяли. */
	private static Boolean mixinChecked;
	private static Field themeField;
	private static Field themesField;
	private static Field uiSizeField;
	private static Field tabField;
	private static Class<?> menuClass;
	/** Уже применённые цвета и размер; null — ещё не читали. */
	private static int[] appliedColors;
	private static int appliedUi = -1;
	/** Имя темы, о котором писали в лог: смена цвета логируется только при переключении. */
	private static String appliedName;
	private static float uiScale = 1f;
	/** Аксессоры цвета: у их записи один класс на всю тему, ищем их один раз. */
	private static Class<?> colorType;
	private static Method[] colorMethods;

	private IntegrationLook() {
	}

	/** Масштаб их интерфейса: 100 % — единица, как у них по умолчанию. */
	public static float scale() {
		return uiScale;
	}

	/** При старте: к первому же открытому окну уже их цвета. */
	public static void load() {
		read();
	}

	/**
	 * Тик клиента и кадр нашего оверлея: тема и размер подхватываются сразу,
	 * как только их поменяли в настройках IntegrationMod — без задержки в секунду.
	 */
	public static void tick() {
		read();
	}

	private static void read() {
		if (failed || !FabricLoader.getInstance().isModLoaded(MOD_ID)) {
			return;
		}
		try {
			if (!ensureMenu()) {
				return;
			}
			String name = String.valueOf(themeField.get(null));
			Object theme = ((Map<?, ?>) themesField.get(null)).get(name);
			if (theme == null) {
				return;
			}
			int ui = uiSizeField.getInt(null);
			int[] colors = colorsOf(theme);
			// Сравниваем сами цвета, а не имя темы: правки цветов в их настройках
			// подхватываются так же сразу, как и переключение готовой темы.
			if (ui == appliedUi && Arrays.equals(colors, appliedColors)) {
				return;
			}
			uiScale = Math.max(0.6f, Math.min(1.6f, ui / 100f));
			Theme.adopt(colors[0], colors[1], colors[2], colors[3], colors[4]);
			appliedColors = colors;
			appliedUi = ui;
			if (!name.equals(appliedName)) {
				appliedName = name;
				LOGGER.info("discbox: палитра IntegrationMod — {} (интерфейс {}%)", name, ui);
			}
		} catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
			failed = true;
			LOGGER.warn("discbox: палитра IntegrationMod недоступна, остаются свои цвета", error);
		}
	}

	/** Загружен ли мод и нашлись ли у его меню нужные поля. */
	public static boolean present() {
		return !failed && FabricLoader.getInstance().isModLoaded(MOD_ID);
	}

	/** Открыт ли сейчас раздел музыки в их меню. */
	public static boolean tabIs(String id) {
		if (!present() || !ensureMenu()) {
			return false;
		}
		try {
			return id.equals(tabField.get(null));
		} catch (IllegalAccessException | RuntimeException error) {
			failed = true;
			return false;
		}
	}

	/**
	 * Влился ли наш миксин в их экран: у чужих сборок дескрипторы могли смениться,
	 * и тогда вкладки в меню не будет — плеер надо открыть своим окном.
	 */
	public static boolean mixinApplied() {
		if (mixinChecked != null) {
			return mixinChecked;
		}
		if (!present() || !ensureMenu()) {
			return false;
		}
		try {
			Class<?> screen = Class.forName(MENU + "$MenuScreen", false, menuClass.getClassLoader());
			for (Method method : screen.getDeclaredMethods()) {
				// Mixin может переименовать обработчик в handler$hash$discbox$...
				if (method.getName().contains("discbox$")) {
					mixinChecked = Boolean.TRUE;
					return true;
				}
			}
			mixinChecked = Boolean.FALSE;
			LOGGER.warn("discbox: миксин меню IntegrationMod не применился — плеер откроется своим окном");
		} catch (ClassNotFoundException | RuntimeException error) {
			mixinChecked = Boolean.FALSE;
			LOGGER.warn("discbox: экран меню IntegrationMod недоступен — плеер откроется своим окном");
		}
		return false;
	}

	/**
	 * Открывает их меню сразу на музыке: с IntegrationMod плеер живёт внутри
	 * него, а не отдельным окном.
	 */
	public static boolean openMusicTab() {
		if (!mixinApplied()) {
			return false;
		}
		try {
			tabField.set(null, MUSIC_TAB);
			Method open = menuClass.getDeclaredMethod("open", String.class);
			open.setAccessible(true);
			open.invoke(null, MUSIC_TAB);
			return true;
		} catch (ReflectiveOperationException | RuntimeException error) {
			failed = true;
			LOGGER.warn("discbox: меню IntegrationMod не открылось, плеер откроется своим окном", error);
			return false;
		}
	}

	/** Переключает их меню на музыку, когда экран уже открыт. */
	public static boolean selectMusicTab() {
		if (!present() || !ensureMenu()) {
			return false;
		}
		try {
			tabField.set(null, MUSIC_TAB);
			return true;
		} catch (IllegalAccessException | RuntimeException error) {
			failed = true;
			return false;
		}
	}

	private static boolean ensureMenu() {
		if (themeField != null) {
			return true;
		}
		if (failed) {
			return false;
		}
		try {
			menuClass = Class.forName(MENU);
			themeField = field(menuClass, "theme");
			themesField = field(menuClass, "THEMES");
			uiSizeField = field(menuClass, "uiSize");
			tabField = field(menuClass, "tab");
			return true;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
			failed = true;
			LOGGER.warn("discbox: меню IntegrationMod не подошло — интеграция отключена", error);
			return false;
		}
	}

	private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
		Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	/**
	 * Пять опорных цветов их записи: аксессоры публичные, сам класс — пакетный,
	 * поэтому ищем и открываем их один раз на класс, а не на каждый кадр.
	 */
	private static int[] colorsOf(Object theme) throws ReflectiveOperationException {
		Class<?> type = theme.getClass();
		if (type != colorType) {
			Method[] found = new Method[COLOR_KEYS.length];
			for (int i = 0; i < COLOR_KEYS.length; i++) {
				found[i] = type.getMethod(COLOR_KEYS[i]);
				found[i].setAccessible(true);
			}
			colorMethods = found;
			colorType = type;
		}
		int[] colors = new int[COLOR_KEYS.length];
		for (int i = 0; i < COLOR_KEYS.length; i++) {
			colors[i] = ((Number) colorMethods[i].invoke(theme)).intValue() & 0xFFFFFF;
		}
		return colors;
	}
}
