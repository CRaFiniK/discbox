package dev.danik.discbox.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.danik.discbox.provider.MusicTrack;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Текст песни из LRCLIB — открытой базы без ключей и регистрации.
 *
 * <p>Сервис отдаёт LRC с таймкодами (`[01:23.45]строка`), поэтому текст можно
 * подсвечивать по позиции трека. Если синхронного текста нет, берём обычный —
 * он показывается без подсветки.</p>
 */
final class LyricsProvider {
	/** Одна строка текста; {@code seconds < 0} — таймкода нет. */
	record Line(double seconds, String text) {
	}

	private static final String BASE = "https://lrclib.net/api/";
	/** LRCLIB просит представиться: без этого часть запросов отклоняется. */
	private static final String USER_AGENT = "Discbox (https://github.com/CRaFiniK/discbox)";

	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10))
			.build();

	private LyricsProvider() {
	}

	/** Строки текста для трека; пустой список — текста нет. */
	static CompletableFuture<List<Line>> fetch(MusicTrack track) {
		String url = BASE + "get?artist_name=" + enc(firstArtist(track.artists()))
				+ "&track_name=" + enc(track.title())
				+ "&duration=" + Math.max(0, track.durationMs() / 1000);
		HttpRequest request = HttpRequest.newBuilder(URI.create(url))
				.header("User-Agent", USER_AGENT)
				.timeout(Duration.ofSeconds(20))
				.GET()
				.build();
		return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
				.thenApply(LyricsProvider::read);
	}

	private static List<Line> read(HttpResponse<String> response) {
		if (response.statusCode() / 100 != 2) {
			return List.of();
		}
		JsonElement parsed = JsonParser.parseString(response.body());
		if (!parsed.isJsonObject()) {
			return List.of();
		}
		JsonObject json = parsed.getAsJsonObject();
		String synced = text(json, "syncedLyrics");
		if (!synced.isBlank()) {
			return parse(synced);
		}
		String plain = text(json, "plainLyrics");
		return plain.isBlank() ? List.of() : plain(plain);
	}

	/** LRC: у строки может быть несколько таймкодов, служебные теги без времени пропускаем. */
	static List<Line> parse(String lrc) {
		List<Line> lines = new ArrayList<>();
		for (String raw : lrc.split("\n")) {
			String row = raw.strip();
			if (row.isEmpty()) {
				continue;
			}
			double seconds = -1;
			int index = 0;
			while (index < row.length() && row.charAt(index) == '[') {
				int close = row.indexOf(']', index);
				if (close < 0) {
					break;
				}
				double stamp = timestamp(row.substring(index + 1, close));
				if (stamp >= 0) {
					seconds = stamp;
				}
				index = close + 1;
			}
			String line = row.substring(Math.min(index, row.length())).trim();
			if (seconds >= 0) {
				lines.add(new Line(seconds, line));
			}
		}
		return lines;
	}

	/** Обычный текст: каждая строка без таймкода. */
	private static List<Line> plain(String text) {
		List<Line> lines = new ArrayList<>();
		for (String raw : text.split("\n")) {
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
			double seconds = Double.parseDouble(value.substring(colon + 1));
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

	private static String text(JsonObject json, String key) {
		JsonElement value = json.get(key);
		return value == null || value.isJsonNull() ? "" : value.getAsString();
	}

	private static String enc(String value) {
		return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
	}
}
