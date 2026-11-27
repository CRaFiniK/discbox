package dev.danik.discbox.provider.audius;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.danik.discbox.provider.MusicTrack;

import java.io.IOException;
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
import java.util.concurrent.CompletionException;

/**
 * Клиент Audius — сервиса без ключей: достаточно параметра {@code app_name},
 * аккаунт и токен не нужны.
 *
 * <p>Треки отдаются прямо в MP3, поэтому мод играет их как есть. Публичный вход
 * {@code api.audius.co} иногда закрыт (Cloudflare отдаёт 403 на некоторые сети),
 * поэтому есть список узлов-провайдеров и понятное сообщение, когда недоступны
 * все.</p>
 */
public final class AudiusApi {
	private static final String USER_AGENT = "Mozilla/5.0 (compatible; DiscboxMod)";
	/** Имя приложения: Audius просит его в каждом запросе и по нему считает лимиты. */
	private static final String APP = "Discbox";
	/** Размер страницы поиска: столько строк помещается в список с запасом. */
	public static final int PAGE = 30;

	/** Узлы по умолчанию: сначала публичный вход, затем известные узлы discovery. */
	private static final List<String> NODES = List.of(
			"https://api.audius.co",
			"https://discoveryprovider.audius.co",
			"https://discoveryprovider2.audius.co",
			"https://discoveryprovider3.audius.co");

	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	/** Узел, который ответил первым; пусто — ещё не выбирали. */
	private volatile String node = "";

	// ---------------------------------------------------------------- поиск и волна

	public CompletableFuture<List<MusicTrack>> search(String query, int page) {
		int offset = Math.max(0, page) * PAGE;
		return call("/v1/tracks/search?query=" + enc(query) + "&limit=" + PAGE + "&offset=" + offset)
				.thenApply(AudiusApi::tracks);
	}

	/** Trending вместо «Моей волны»: персональных рекомендаций без аккаунта нет. */
	public CompletableFuture<List<MusicTrack>> trending(int offset, int limit) {
		return call("/v1/tracks/trending?limit=" + limit + "&offset=" + Math.max(0, offset))
				.thenApply(AudiusApi::tracks);
	}

	// ---------------------------------------------------------------- скачивание

	/** Байты MP3: {@code /stream} отдаёт редирект на CDN, его и проходим. */
	public CompletableFuture<byte[]> download(String trackId) {
		return node().thenCompose(base -> {
			HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/v1/tracks/" + enc(trackId)
							+ "/stream?app_name=" + APP))
					.header("User-Agent", USER_AGENT)
					.timeout(Duration.ofMinutes(2))
					.GET()
					.build();
			return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
		}).thenApply(response -> {
			if (response.statusCode() / 100 != 2) {
				throw new CompletionException(new IOException(
						"Audius не отдал трек: HTTP " + response.statusCode()));
			}
			byte[] body = response.body();
			if (body == null || body.length == 0) {
				throw new CompletionException(new IOException("Audius вернул пустой файл"));
			}
			return body;
		});
	}

	// ---------------------------------------------------------------- HTTP/JSON

	private CompletableFuture<JsonElement> call(String path) {
		return node().thenCompose(base -> {
			HttpRequest request = HttpRequest.newBuilder(URI.create(base + path + "&app_name=" + APP))
					.header("User-Agent", USER_AGENT)
					.header("Accept", "application/json")
					.timeout(Duration.ofSeconds(30))
					.GET()
					.build();
			return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		}).thenApply(response -> {
			int status = response.statusCode();
			if (status / 100 != 2) {
				throw new CompletionException(new IOException(problem(status)));
			}
			JsonElement parsed = JsonParser.parseString(response.body());
			if (!parsed.isJsonObject()) {
				throw new CompletionException(new IOException("Audius ответил не JSON"));
			}
			JsonElement data = parsed.getAsJsonObject().get("data");
			return data == null ? parsed.getAsJsonObject() : data;
		});
	}

	/**
	 * Узел, который реально отвечает: публичный вход и discovery-узлы различаются
	 * доступностью от сети до сети, поэтому берём первый успешный.
	 */
	private CompletableFuture<String> node() {
		String known = node;
		if (!known.isEmpty()) {
			return CompletableFuture.completedFuture(known);
		}
		return CompletableFuture.supplyAsync(() -> {
			IOException last = null;
			for (String candidate : NODES) {
				try {
					HttpRequest request = HttpRequest.newBuilder(URI.create(
									candidate + "/v1/tracks/trending?limit=1&app_name=" + APP))
							.header("User-Agent", USER_AGENT)
							.header("Accept", "application/json")
							.timeout(Duration.ofSeconds(10))
							.GET()
							.build();
					HttpResponse<Void> response = HTTP.send(request, HttpResponse.BodyHandlers.discarding());
					if (response.statusCode() == 200) {
						node = candidate;
						return candidate;
					}
					last = new IOException(problem(response.statusCode()));
				} catch (IOException error) {
					last = error;
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					break;
				}
			}
			throw new CompletionException(last != null ? last
					: new IOException("Audius недоступен: ни один узел не ответил"));
		});
	}

	/** Понятный текст вместо голого кода: 403 у Audius — это блокировка сети. */
	private static String problem(int status) {
		return switch (status) {
			case 403, 429 -> "Audius не пускает с этой сети (HTTP " + status
					+ "): обычно помогает VPN или другая сеть";
			case 404 -> "Audius не нашёл трек (HTTP 404)";
			default -> "Audius ответил HTTP " + status;
		};
	}

	// ---------------------------------------------------------------- разбор ответа

	private static List<MusicTrack> tracks(JsonElement data) {
		List<MusicTrack> tracks = new ArrayList<>();
		if (data == null || !data.isJsonArray()) {
			return tracks;
		}
		for (JsonElement element : data.getAsJsonArray()) {
			if (!element.isJsonObject()) {
				continue;
			}
			MusicTrack track = map(element.getAsJsonObject());
			if (track != null) {
				tracks.add(track);
			}
		}
		return tracks;
	}

	static MusicTrack map(JsonObject json) {
		String id = str(json, "id", "");
		if (id.isEmpty()) {
			return null;
		}
		String artist = "";
		JsonObject user = child(json, "user");
		if (user != null) {
			artist = str(user, "name", "");
		}
		String title = str(json, "title", "Audius");
		long durationMs = Math.round(num(json, "duration") * 1000);
		return new MusicTrack(AudiusMusicProvider.ID, id, "", title, artist, durationMs, artwork(json));
	}

	/** Обложка: у Audius это объект с размерами, 480 хватает и списку, и карточке. */
	private static String artwork(JsonObject json) {
		JsonObject art = child(json, "artwork");
		if (art == null) {
			return "";
		}
		for (String size : List.of("480x480", "1000x1000", "150x150")) {
			String url = str(art, size, "");
			if (!url.isEmpty()) {
				return url;
			}
		}
		return "";
	}

	private static JsonObject child(JsonObject parent, String key) {
		JsonElement value = parent.get(key);
		return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
	}

	private static String str(JsonObject json, String key, String fallback) {
		JsonElement value = json.get(key);
		return value == null || value.isJsonNull() ? fallback : value.getAsString();
	}

	private static double num(JsonObject json, String key) {
		JsonElement value = json.get(key);
		try {
			return value == null || value.isJsonNull() ? 0 : value.getAsDouble();
		} catch (RuntimeException error) {
			return 0;
		}
	}

	private static String enc(String value) {
		return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
	}
}
