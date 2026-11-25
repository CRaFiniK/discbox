package dev.danik.yandexmusic.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Настройки мода. Токены хранятся отдельно для каждого сервиса, поэтому
 * добавление нового провайдера (Spotify и т.п.) не ломает уже настроенный.
 */
public final class MusicConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static MusicConfig instance;

	/** providerId -> OAuth-токен */
	public Map<String, String> tokens = new HashMap<>();
	public String provider = "yandex";
	public float volume = 0.7f;

	public static MusicConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	private static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve("yandex-music.json");
	}

	private static MusicConfig load() {
		Path file = path();
		if (Files.exists(file)) {
			try {
				MusicConfig parsed = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), MusicConfig.class);
				if (parsed != null) {
					if (parsed.tokens == null) {
						parsed.tokens = new HashMap<>();
					}
					return parsed;
				}
			} catch (Exception ignored) {
				// повреждённый конфиг — начинаем с чистого
			}
		}
		return new MusicConfig();
	}

	public void save() {
		try {
			Files.createDirectories(path().getParent());
			Files.writeString(path(), GSON.toJson(this), StandardCharsets.UTF_8);
		} catch (IOException ignored) {
		}
	}
}
