package dev.danik.discbox.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Настройки мода. Токены хранятся отдельно для каждого сервиса, поэтому
 * добавление нового провайдера (Spotify и т.п.) не ломает уже настроенный.
 *
 * <p>Файл раньше назывался {@code yandex-music.json}; если он ещё есть,
 * настройки подхватываются оттуда и сразу переезжают в {@code discbox.json}.</p>
 */
public final class DiscboxConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final String LEGACY_FILE = "yandex-music.json";
	private static DiscboxConfig instance;

	/** providerId -> OAuth-токен */
	public Map<String, String> tokens = new HashMap<>();
	public String provider = "yandex";
	public float volume = 0.7f;
	/** Положение карточки «сейчас играет»: 0..1 от доступного места экрана. */
	public float hudX = 1f;
	public float hudY = 0f;
	/** Скрыта ли карточка «сейчас играет» (клавиша H или кнопка в плеере). */
	public boolean hudHidden = false;
	/** Последние поисковые запросы — по ним ходят стрелками в поле поиска. */
	public List<String> searchHistory = new ArrayList<>();
	/**
	 * Палитра интерфейса: имя цвета -> RGB без альфы. Пустая карта —
	 * исходная тема мода.
	 */
	public Map<String, Integer> theme = new HashMap<>();
	/** Последний адрес и код совместной прослушки — чтобы не вписывать заново. */
	public String partyAddress = "";
	public String partyCode = "";

	public static DiscboxConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	private static Path configDir() {
		return FabricLoader.getInstance().getConfigDir();
	}

	private static Path path() {
		return configDir().resolve("discbox.json");
	}

	private static DiscboxConfig load() {
		Path file = path();
		boolean migrated = false;
		if (!Files.exists(file)) {
			Path legacy = configDir().resolve(LEGACY_FILE);
			if (Files.exists(legacy)) {
				file = legacy;
				migrated = true;
			}
		}

		DiscboxConfig parsed = read(file);
		if (parsed == null) {
			return new DiscboxConfig();
		}
		if (migrated) {
			parsed.save();
		}
		return parsed;
	}

	private static DiscboxConfig read(Path file) {
		if (!Files.exists(file)) {
			return null;
		}
		try {
			DiscboxConfig parsed = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), DiscboxConfig.class);
			if (parsed != null) {
				if (parsed.tokens == null) {
					parsed.tokens = new HashMap<>();
				}
				if (parsed.theme == null) {
					parsed.theme = new HashMap<>();
				}
				if (parsed.searchHistory == null) {
					parsed.searchHistory = new ArrayList<>();
				}
				if (parsed.partyAddress == null) {
					parsed.partyAddress = "";
				}
				if (parsed.partyCode == null) {
					parsed.partyCode = "";
				}
				return parsed;
			}
		} catch (Exception ignored) {
			// повреждённый конфиг — начинаем с чистого
		}
		return null;
	}

	public void save() {
		try {
			Files.createDirectories(path().getParent());
			Files.writeString(path(), GSON.toJson(this), StandardCharsets.UTF_8);
		} catch (IOException ignored) {
		}
	}
}
