package dev.danik.discbox.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.util.Http;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Текст песни из LRCLIB — открытой базы без ключей и регистрации.
 *
 * <p>Сервис отдаёт LRC с таймкодами (`[01:23.45]строка`), поэтому текст можно
 * подсвечивать по позиции трека. Если синхронного текста нет, берём обычный —
 * он показывается без таймкодов.</p>
 *
 * <p>Точный запрос по исполнителю, названию и длительности часто промахивается:
 * в базе тот же трек подписан без «feat.» и «Remastered». Поэтому пустой ответ
 * добирается поиском, а из найденного берётся ближайший по длительности
 * синхронный текст.</p>
 *
 * <p>Разобранные строки помнятся в памяти и на диске (каталог
 * {@code config/discbox-lyrics}): возврат к треку, перезапуск игры и офлайн
 * больше не ходят в сеть. Параллельные запросы одного трека склеиваются в один.</p>
 */
final class LyricsProvider {
	/** Одна строка текста; {@code seconds < 0} — таймкода нет. */
	record Line(double seconds, String text) {
	}

	private static final String BASE = "https://lrclib.net/api/";
	/** LRCLIB просит представиться: без этого часть запросов отклоняется. */
	private static final String USER_AGENT = "Discbox (https://github.com/CRaFiniK/discbox)";
	/** Сколько треков помним: текст песни — это единицы килобайт. */
	private static final int CACHE_SIZE = 64;

	/** providerId-id-title -> строки; пустой список тоже результат (текста нет). */
	private static final Map<String, List<Line>> CACHE = new LinkedHashMap<>(16, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, List<Line>> eldest) {
			return size() > CACHE_SIZE;
		}
	};
	/** Запросы, которые сейчас в полёте: второй такой же не нужен. */
	private static final Map<String, CompletableFuture<List<Line>>> PENDING = new ConcurrentHashMap<>();
	/** Треки, про которые база сказала «инструментал»: петь нечего. */
	private static final Set<String> INSTRUMENTAL = ConcurrentHashMap.newKeySet();

	private LyricsProvider() {
	}

	/** Ключ трека в кэше и в настройках сдвига: у разных сервисов нумерация своя. */
	static String keyOf(MusicTrack track) {
		if (track == null || track.id() == null || track.id().isBlank()) {
			return "";
		}
		return track.providerId() + "-" + track.id() + "|" + track.title();
	}

	/** База считает трек инструментальным: в окне текста петь нечего. */
	static boolean instrumental(MusicTrack track) {
		String key = keyOf(track);
		return !key.isEmpty() && INSTRUMENTAL.contains(key);
	}

	/** Строки текста; пустой список — текста нет или сеть не ответила. */
	static CompletableFuture<List<Line>> fetch(MusicTrack track) {
		String key = keyOf(track);
		if (key.isEmpty()) {
			return CompletableFuture.completedFuture(List.of());
		}
		synchronized (CACHE) {
			List<Line> cached = CACHE.get(key);
			if (cached != null) {
				return CompletableFuture.completedFuture(cached);
			}
		}
		List<Line> saved = readDisk(key);
		if (saved != null) {
			remember(key, saved);
			return CompletableFuture.completedFuture(saved);
		}
		return PENDING.computeIfAbsent(key, ignored -> request(track)
				.exceptionally(error -> List.of())
				.thenApply(lines -> {
					remember(key, lines);
					if (!lines.isEmpty()) {
						writeDisk(key, lines);
					}
					PENDING.remove(key);
					return lines;
				}));
	}

	/** Сбрасывает память и файлы: нужен тестам и кнопке очистки кэша. */
	static void clearCache() {
		synchronized (CACHE) {
			CACHE.clear();
		}
		INSTRUMENTAL.clear();
		Path dir = dir();
		if (!Files.isDirectory(dir)) {
			return;
		}
		try (var files = Files.list(dir)) {
			files.forEach(file -> {
				try {
					Files.deleteIfExists(file);
				} catch (IOException ignored) {
					// файл занят — переживём, в памяти уже пусто
				}
			});
		} catch (IOException ignored) {
			// каталог недоступен — чистить нечего
		}
	}

	/** Сколько треков уже известно — для строки состояния кэша. */
	static int cachedTracks() {
		synchronized (CACHE) {
			return CACHE.size();
		}
	}

	private static void remember(String key, List<Line> lines) {
		synchronized (CACHE) {
			CACHE.put(key, lines);
		}
	}

	/** Сначала точный запрос, потом поиск: промах в имени — не повод остаться без текста. */
	private static CompletableFuture<List<Line>> request(MusicTrack track) {
		return exact(track).thenCompose(lines -> lines.isEmpty()
				? find(track)
				: CompletableFuture.completedFuture(lines));
	}

	private static CompletableFuture<List<Line>> exact(MusicTrack track) {
		String url = BASE + "get?artist_name=" + enc(firstArtist(track.artists()))
				+ "&track_name=" + enc(track.title())
				+ "&duration=" + Math.max(0, track.durationMs() / 1000);
		return send(url).thenApply(response -> read(response, keyOf(track)));
	}

	private static CompletableFuture<List<Line>> find(MusicTrack track) {
		String url = BASE + "search?track_name=" + enc(core(track.title()))
				+ "&artist_name=" + enc(firstArtist(track.artists()));
		return send(url).thenApply(response -> readSearch(response, track));
	}

	private static CompletableFuture<HttpResponse<String>> send(String url) {
		HttpRequest request = HttpRequest.newBuilder(URI.create(url))
				.header("User-Agent", USER_AGENT)
				.timeout(Duration.ofSeconds(20))
				.GET()
				.build();
		return Http.client().sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
	}

	private static List<Line> read(HttpResponse<String> response, String key) {
		if (response.statusCode() / 100 != 2) {
			return List.of();
		}
		JsonElement parsed = JsonParser.parseString(response.body());
		if (!parsed.isJsonObject()) {
			return List.of();
		}
		return from(parsed.getAsJsonObject(), key);
	}

	/** Синхронный текст важнее обычного; если нет ни того, ни другого — инструментал. */
	private static List<Line> from(JsonObject json, String key) {
		String synced = text(json, "syncedLyrics");
		if (!synced.isBlank()) {
			return parse(synced);
		}
		String plain = text(json, "plainLyrics");
		if (!plain.isBlank()) {
			return plain(plain);
		}
		if (flag(json, "instrumental") && !key.isEmpty()) {
			INSTRUMENTAL.add(key);
		}
		return List.of();
	}

	/**
	 * Поиск отдаёт список вариантов. Берём тот, у которого есть синхронный текст и
	 * длительность ближе к нашей: каверы и концертные версии иначе подсвечивались
	 * бы не в такт.
	 */
	private static List<Line> readSearch(HttpResponse<String> response, MusicTrack track) {
		if (response.statusCode() / 100 != 2) {
			return List.of();
		}
		JsonElement parsed = JsonParser.parseString(response.body());
		if (!parsed.isJsonArray()) {
			return List.of();
		}
		long duration = Math.max(0, track.durationMs());
		JsonObject best = null;
		long bestScore = Long.MAX_VALUE;
		for (JsonElement element : parsed.getAsJsonArray()) {
			if (!element.isJsonObject()) {
				continue;
			}
			JsonObject row = element.getAsJsonObject();
			boolean synced = !text(row, "syncedLyrics").isBlank();
			if (!synced && text(row, "plainLyrics").isBlank()) {
				continue;
			}
			// обычный текст годится, только если синхронного нет ни у кого
			long score = (synced ? 0 : 1_000_000_000L) + Math.abs(durationOf(row) - duration);
			if (score < bestScore) {
				bestScore = score;
				best = row;
			}
		}
		return best == null ? List.of() : from(best, keyOf(track));
	}

	private static long durationOf(JsonObject row) {
		JsonElement value = row.get("duration");
		return value == null || value.isJsonNull() ? 0 : Math.round(value.getAsDouble() * 1000);
	}

	/**
	 * Разбор LRC.
	 *
	 * <p>Учитываются: несколько таймкодов в строке (`[00:10.00][01:20.00]припев` —
	 * припев появится дважды), дробные доли и запятая вместо точки, тег
	 * {@code [offset:±мс]} (сдвигает весь текст), любые другие теги вида
	 * {@code [ar:…]} пропускаются. Пустые строки не показываем — иначе окно
	 * мигало бы пустыми строками; результат сортируется по времени и чистится
	 * от повторов.</p>
	 */
	static List<Line> parse(String lrc) {
		if (lrc == null || lrc.isBlank()) {
			return List.of();
		}
		// сдвиг действует на весь файл, поэтому сначала ищем его
		long offsetMillis = 0;
		for (String raw : lrc.split("\\R")) {
			String row = raw.strip();
			if (row.length() > 8 && row.regionMatches(true, 0, "[offset:", 0, 8)) {
				int close = row.indexOf(']');
				if (close > 8) {
					offsetMillis = parseOffset(row.substring(8, close));
				}
			}
		}
		double offset = offsetMillis / 1000.0;

		List<Line> lines = new ArrayList<>();
		for (String raw : lrc.split("\\R")) {
			String row = raw.strip();
			if (row.isEmpty()) {
				continue;
			}
			List<Double> stamps = new ArrayList<>();
			int index = 0;
			while (index < row.length() && row.charAt(index) == '[') {
				int close = row.indexOf(']', index);
				if (close < 0) {
					break;
				}
				double stamp = timestamp(row.substring(index + 1, close));
				if (stamp >= 0) {
					stamps.add(stamp + offset);
				}
				index = close + 1;
			}
			String text = row.substring(Math.min(index, row.length())).trim();
			if (stamps.isEmpty() || text.isEmpty()) {
				continue;
			}
			for (double seconds : stamps) {
				lines.add(new Line(Math.max(0, seconds), text));
			}
		}
		lines.sort(Comparator.comparingDouble(Line::seconds));
		List<Line> unique = new ArrayList<>(lines.size());
		for (Line line : lines) {
			if (unique.isEmpty() || !same(unique.get(unique.size() - 1), line)) {
				unique.add(line);
			}
		}
		return unique;
	}

	private static boolean same(Line left, Line right) {
		return left.text().equals(right.text()) && Math.abs(left.seconds() - right.seconds()) < 0.001;
	}

	/** «+250» или «-500» в теге [offset:…]; мусор считаем нулём. */
	private static long parseOffset(String value) {
		try {
			return Long.parseLong(value.trim());
		} catch (NumberFormatException error) {
			return 0;
		}
	}

	/** Обычный текст: каждая непустая строка без таймкода. */
	private static List<Line> plain(String text) {
		List<Line> lines = new ArrayList<>();
		for (String raw : text.split("\\R")) {
			String line = raw.strip();
			if (!line.isEmpty()) {
				lines.add(new Line(-1, line));
			}
		}
		return lines;
	}

	/** «[01:23.45]» → 83.45 секунды; служебный тег («ar:…») → -1. */
	private static double timestamp(String value) {
		int colon = value.indexOf(':');
		if (colon < 0) {
			return -1;
		}
		try {
			double minutes = Double.parseDouble(value.substring(0, colon).trim());
			double seconds = Double.parseDouble(value.substring(colon + 1).trim().replace(',', '.'));
			if (minutes < 0 || seconds < 0) {
				return -1;
			}
			return minutes * 60 + seconds;
		} catch (NumberFormatException error) {
			return -1;
		}
	}

	/** В базе трек ищется по одному исполнителю: «A, B» → «A». */
	private static String firstArtist(String artists) {
		if (artists == null) {
			return "";
		}
		int comma = artists.indexOf(',');
		return (comma > 0 ? artists.substring(0, comma) : artists).trim();
	}

	/**
	 * Название без приписок: в базе трек часто подписан короче — «(Remastered)»,
	 * «[Live]», «feat. …» там просто нет.
	 */
	private static String core(String title) {
		if (title == null) {
			return "";
		}
		String value = title.replaceAll("\\([^)]*\\)|\\[[^\\]]*\\]", " ")
				.replaceAll("(?i)\\s+(feat|ft|prod)\\.?\\s.*$", " ")
				.replaceAll("\\s+", " ")
				.trim();
		return value.isEmpty() ? title.trim() : value;
	}

	private static JsonElement value(JsonObject json, String key) {
		JsonElement element = json.get(key);
		return element == null || element.isJsonNull() ? null : element;
	}

	private static String text(JsonObject json, String key) {
		JsonElement element = value(json, key);
		return element == null ? "" : element.getAsString();
	}

	private static boolean flag(JsonObject json, String key) {
		JsonElement element = value(json, key);
		return element != null && element.getAsBoolean();
	}

	private static String enc(String value) {
		return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
	}

	// ---------------------------------------------------------------- диск

	/** Каталог с текстами рядом с конфигом: переживает перезапуск и работает офлайн. */
	private static Path dir() {
		return FabricLoader.getInstance().getConfigDir().resolve("discbox-lyrics");
	}

	private static Path file(String key) {
		return dir().resolve(digest(key) + ".json");
	}

	/** Имя файла: SHA-1 ключа. В ключе есть название трека, в имя ему нельзя. */
	private static String digest(String key) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-1").digest(key.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(hash, 0, 10);
		} catch (NoSuchAlgorithmException error) {
			return Integer.toHexString(key.hashCode());
		}
	}

	/** Текст с диска; {@code null} — файла нет или он испорчен. */
	private static List<Line> readDisk(String key) {
		Path path = file(key);
		if (!Files.isRegularFile(path)) {
			return null;
		}
		try {
			JsonElement parsed = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
			if (!parsed.isJsonArray()) {
				return null;
			}
			List<Line> lines = new ArrayList<>();
			for (JsonElement element : parsed.getAsJsonArray()) {
				JsonObject row = element.getAsJsonObject();
				lines.add(new Line(row.get("s").getAsDouble(), row.get("t").getAsString()));
			}
			return lines.isEmpty() ? null : lines;
		} catch (Exception error) {
			return null;
		}
	}

	private static void writeDisk(String key, List<Line> lines) {
		JsonArray rows = new JsonArray();
		for (Line line : lines) {
			JsonObject row = new JsonObject();
			row.addProperty("s", line.seconds());
			row.addProperty("t", line.text());
			rows.add(row);
		}
		try {
			Files.createDirectories(dir());
			Files.writeString(file(key), rows.toString(), StandardCharsets.UTF_8);
		} catch (IOException ignored) {
			// диск недоступен — текст просто не переживёт перезапуск
		}
	}
}
