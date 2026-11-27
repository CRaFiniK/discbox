package dev.danik.discbox.party;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.danik.discbox.provider.MusicTrack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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

/**
 * Заявки в совместной прослушке: транспортом управляет хост, поэтому гость
 * может только предложить трек, а в очередь его ставит хост.
 *
 * <p>Заявки ходят отдельным методом /request, а не в состоянии сеанса: старый
 * релей без него продолжает работать как раньше — гость вместо заявки получает
 * сообщение, что сервер не обновлён, а сам сеанс при этом не рвётся.</p>
 */
final class PartyRequests {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	/** Отдельный клиент: заявки ждут ответа дольше, чем опрос состояния. */
	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(5))
			.build();

	private PartyRequests() {
	}

	/** Заявка ушла; {@code id} — номер, под которым её видит хост. */
	static CompletableFuture<Integer> send(String code, String name, MusicTrack track) {
		if (code == null || code.isEmpty() || track == null) {
			return CompletableFuture.failedFuture(new IllegalStateException("no session"));
		}
		JsonObject body = new JsonObject();
		body.addProperty("name", name);
		body.add("track", trackBody(track));
		return HTTP.sendAsync(
						HttpRequest.newBuilder(URI.create(Party.relay() + "/request?code=" + encode(code)))
								.timeout(Duration.ofSeconds(15))
								.header("Content-Type", "application/json; charset=utf-8")
								.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
								.build(),
						HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
				.thenApply(response -> {
					if (response.statusCode() != 200) {
						// 404 бывает и «сеанс закрыт», и «релей старый» — для гостя это одно и то же
						throw new IllegalStateException("relay " + response.statusCode());
					}
					JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
					return json.has("id") ? json.get("id").getAsInt() : 0;
				});
	}

	/** Ожидающие заявки; релей без этого метода (404) просто не присылает ничего. */
	static List<Party.Request> fetch(String code) throws IOException, InterruptedException {
		if (code == null || code.isEmpty()) {
			return List.of();
		}
		HttpResponse<String> response = HTTP.send(
				HttpRequest.newBuilder(URI.create(Party.relay() + "/request?code=" + encode(code)))
						.timeout(Duration.ofSeconds(10))
						.GET()
						.build(),
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() != 200) {
			return List.of();
		}
		return parse(response.body());
	}

	/** Убирает разобранную заявку у релея: иначе она вернётся следующим опросом. */
	static void forget(String code, int id) {
		if (code == null || code.isEmpty()) {
			return;
		}
		HTTP.sendAsync(
						HttpRequest.newBuilder(URI.create(Party.relay() + "/request?code=" + encode(code) + "&id=" + id))
								.timeout(Duration.ofSeconds(10))
								.DELETE()
								.build(),
						HttpResponse.BodyHandlers.discarding())
				.exceptionally(error -> {
					LOGGER.debug("discbox: заявка не убралась: {}", error.toString());
					return null;
				});
	}

	/** Разбор ответа GET /request: порядок — как заявки пришли. */
	static List<Party.Request> parse(String json) {
		List<Party.Request> parsed = new ArrayList<>();
		try {
			JsonObject root = JsonParser.parseString(json).getAsJsonObject();
			JsonArray list = root.has("requests") && root.get("requests").isJsonArray()
					? root.getAsJsonArray("requests")
					: new JsonArray();
			for (JsonElement element : list) {
				if (!element.isJsonObject()) {
					continue;
				}
				JsonObject item = element.getAsJsonObject();
				if (!item.has("track") || !item.get("track").isJsonObject()) {
					continue;
				}
				MusicTrack track = trackOf(item.getAsJsonObject("track"));
				if (track.id().isEmpty()) {
					continue;
				}
				parsed.add(new Party.Request(
						item.has("id") ? item.get("id").getAsInt() : 0,
						text(item, "name"),
						track));
			}
		} catch (RuntimeException error) {
			LOGGER.debug("discbox: заявки не разобрались: {}", error.toString());
			return List.of();
		}
		return List.copyOf(parsed);
	}

	private static JsonObject trackBody(MusicTrack track) {
		JsonObject body = new JsonObject();
		body.addProperty("providerId", track.providerId());
		body.addProperty("id", track.id());
		body.addProperty("albumId", track.albumId() == null ? "" : track.albumId());
		body.addProperty("title", track.title());
		body.addProperty("artists", track.artists());
		body.addProperty("durationMs", track.durationMs());
		// обложка локального файла живёт только у гостя — её не передаём
		String artwork = track.artworkUrl();
		body.addProperty("artworkUrl", artwork != null && artwork.startsWith("http") ? artwork : "");
		return body;
	}

	private static MusicTrack trackOf(JsonObject json) {
		return new MusicTrack(
				text(json, "providerId"),
				text(json, "id"),
				text(json, "albumId"),
				text(json, "title"),
				text(json, "artists"),
				json.has("durationMs") ? json.get("durationMs").getAsLong() : 0L,
				text(json, "artworkUrl"));
	}

	private static String text(JsonObject json, String key) {
		return json.has(key) && !json.get(key).isJsonNull() ? json.get(key).getAsString() : "";
	}

	private static String encode(String value) {
		return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
	}
}
