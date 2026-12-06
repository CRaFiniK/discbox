package dev.danik.discbox.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;
import dev.danik.discbox.provider.MusicTrack;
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
 * добавление нового провайдера не ломает уже настроенный.
 *
 * <p>Файл раньше назывался {@code yandex-music.json}; если он ещё есть,
 * настройки подхватываются оттуда и сразу переезжают в {@code discbox.json}.</p>
 */
public final class DiscboxConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final String LEGACY_FILE = "yandex-music.json";
	/** Адрес релея по умолчанию: тот, что поднят на хостинге мода. */
	public static final String DEFAULT_RELAY = "https://stp8610.raigos.fun";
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
	/** Показывать окно с текстом песни (клавиша L). */
	public boolean lyricsWindow = true;
	/**
	 * Сдвиг текста по треку в секундах: больше нуля — текст отстаёт от музыки.
	 * Ключ — «сервис-id|название», правится клавишами в окне текста.
	 */
	public Map<String, Double> lyricsOffset = new HashMap<>();
	/** Масштаб текста песни: 1 — как раньше, разумные значения 0.8..1.6. */
	public float lyricsScale = 1f;
	/** Положение текста в мире долями экрана, как у карточки HUD: 1 — правый низ. */
	public float lyricsHudX = 1f;
	public float lyricsHudY = 1f;
	/** Последние поисковые запросы — по ним ходят стрелками в поле поиска. */
	public List<String> searchHistory = new ArrayList<>();
	/**
	 * Палитра интерфейса: имя цвета -> RGB без альфы. Пустая карта —
	 * исходная тема мода.
	 */
	public Map<String, Integer> theme = new HashMap<>();
	/** Релей совместной прослушки; пусто — берётся {@link #DEFAULT_RELAY}. */
	public String relayUrl = DEFAULT_RELAY;
	/** Последний код совместной прослушки — чтобы не вписывать заново. */
	public String partyCode = "";
	/** Перемешивание и повтор: очередь возвращается при следующем запуске. */
	public boolean shuffle = false;
	/** "all" — по кругу (как раньше), "one" — текущий трек, "off" — без повтора. */
	public String repeat = "all";
	public List<SavedTrack> queue = new ArrayList<>();
	public int queueIndex = -1;
	public boolean queueWave = false;
	/** С какой секунды продолжать сохранённый трек (0 — с начала). */
	public double queuePosition = 0;
	/** Выравнивать громкость между треками: пик измеряется в фоне. */
	public boolean normalizeVolume = true;
	/** Эквалайзер: полосы в дБ (0 — фильтры выключены). */
	public float eqLowDb = 0;
	public float eqMidDb = 0;
	public float eqHighDb = 0;
	/** Кроссфейд между треками в секундах (0 — выключен). */
	public float crossfadeSeconds = 0;
	/** Карточка «сейчас играет» в Discord. */
	public boolean discordRichPresence = true;
	/** client_id приложения Discord; пусто — карточка выключена. */
	public String discordClientId = "";

	/**
	 * Трек в конфиге: записываем поля явно, чтобы файл читался после обновлений.
	 *
	 * <p>В файле ключи короткие ({@code p}, {@code i}, {@code t}): очередь из
	 * сотни треков иначе раздувала конфиг в разы. Старые длинные имена читаются
	 * через {@code alternate}, поэтому сохранённые очереди не теряются.</p>
	 */
	public static final class SavedTrack {
		@SerializedName(value = "p", alternate = "providerId")
		public String providerId = "";
		@SerializedName(value = "i", alternate = "id")
		public String id = "";
		@SerializedName(value = "a", alternate = "albumId")
		public String albumId = "";
		@SerializedName(value = "t", alternate = "title")
		public String title = "";
		@SerializedName(value = "ar", alternate = "artists")
		public String artists = "";
		@SerializedName(value = "d", alternate = "durationMs")
		public long durationMs;
		@SerializedName(value = "u", alternate = "artworkUrl")
		public String artworkUrl = "";

		public static SavedTrack of(MusicTrack track) {
			SavedTrack saved = new SavedTrack();
			saved.providerId = track.providerId();
			saved.id = track.id();
			saved.albumId = track.albumId() == null ? "" : track.albumId();
			saved.title = track.title();
			saved.artists = track.artists();
			saved.durationMs = track.durationMs();
			saved.artworkUrl = track.artworkUrl();
			return saved;
		}

		public MusicTrack toTrack() {
			return new MusicTrack(providerId, id, albumId, title, artists, durationMs, artworkUrl);
		}
	}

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
				if (parsed.lyricsOffset == null) {
					parsed.lyricsOffset = new HashMap<>();
				}
				if (parsed.searchHistory == null) {
					parsed.searchHistory = new ArrayList<>();
				}
				if (parsed.relayUrl == null || parsed.relayUrl.isBlank()) {
					parsed.relayUrl = DEFAULT_RELAY;
				}
				if (parsed.partyCode == null) {
					parsed.partyCode = "";
				}
				if (parsed.repeat == null) {
					parsed.repeat = "all";
				}
				if (parsed.queue == null) {
					parsed.queue = new ArrayList<>();
				}
				// без сервиса и id трек не открыть: такие записи из файла отбрасываем
				parsed.queue.removeIf(track -> track == null
						|| track.id == null || track.id.isBlank()
						|| track.providerId == null || track.providerId.isBlank());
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
