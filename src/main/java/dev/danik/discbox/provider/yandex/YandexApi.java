package dev.danik.discbox.provider.yandex;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.provider.Playlist;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.concurrent.CompletionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Клиент API Яндекс Музыки (api.music.yandex.net).
 *
 * <p>Ссылку на поток сервис выдаёт через {@code /get-file-info}: запрос
 * подписывается HMAC-SHA256 по строке {@code ts + trackId + quality + codecs + transport},
 * транспорт {@code raw} отдаёт незашифрованный MP3. Для этого нужен «веб»-профиль
 * заголовков, поэтому запросы потоков идут с ним, а служебные — с профилем
 * Android-клиента (он дружелюбнее к OAuth-токену). Если подпись перестанет
 * работать, остаётся старый путь {@code /tracks/{id}/download-info}.</p>
 */
public final class YandexApi {
	private static final String BASE = "https://api.music.yandex.net";
	private static final String ANDROID_CLIENT = "YandexMusicAndroid/24023621";
	private static final String WEB_CLIENT = "YandexMusicWebNext/1.0.0";
	private static final String USER_AGENT = "Mozilla/5.0 (compatible; YandexMusicMod)";
	/** Ключ подписи из веб-плеера; меняется вместе с фронтендом сервиса. */
	private static final String SIGN_SECRET = "7tvSmFbyf5hJnIHhCimDDD";
	/** Сколько id истории влезает в queue волны (проверено до 80; 100 — с запасом). */
	private static final int MAX_QUEUE_IDS = 100;

	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(15))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	private volatile String token = "";
	/** id аккаунта для лайков и плейлистов; кэшируется после первого запроса. */
	private volatile String uid = "";

	public void setToken(String token) {
		this.token = token == null ? "" : token.trim();
		this.uid = "";
	}

	public boolean hasToken() {
		return !token.isEmpty();
	}

	// ---------------------------------------------------------------- аккаунт и поиск

	public CompletableFuture<String> accountName() {
		return getJson("/account/status").thenApply(root -> {
			JsonObject account = child(child(root, "result"), "account");
			if (account == null) {
				return "аккаунт";
			}
			return str(account, "displayName", str(account, "login", "аккаунт"));
		});
	}

	public CompletableFuture<List<MusicTrack>> search(String text) {
		return search(text, 0);
	}

	/** Страница поиска: 0 — первая, дальше по одному экрану. */
	public CompletableFuture<List<MusicTrack>> search(String text, int page) {
		String query = URLEncoder.encode(text, StandardCharsets.UTF_8);
		int safePage = Math.max(0, page);
		return getJson("/search?text=" + query + "&type=track&page=" + safePage + "&nocorrect=false").thenApply(root -> {
			List<MusicTrack> tracks = new ArrayList<>();
			JsonObject result = child(root, "result");
			JsonObject container = result == null ? null : child(result, "tracks");
			JsonArray results = container == null ? null : container.getAsJsonArray("results");
			if (results != null) {
				for (JsonElement element : results) {
					MusicTrack track = mapTrack(obj(element));
					if (track != null) {
						tracks.add(track);
					}
				}
			}
			return tracks;
		});
	}

	public CompletableFuture<List<MusicTrack>> personalWave() {
		return personalWave(List.of());
	}

	/**
	 * Следующая порция волны. В {@code queue} сервис ждёт список уже известных
	 * треков через запятую и не повторяет их. Один id вместо списка сервис
	 * принимает как обычный старт: проверено на живом API — порция на 2–3 трека
	 * из 5 совпадала с предыдущей, из-за чего волна топталась на месте.
	 */
	public CompletableFuture<List<MusicTrack>> personalWave(List<String> history) {
		String queue = "";
		if (history != null && !history.isEmpty()) {
			String joined = history.stream()
					.filter(id -> id != null && !id.isBlank())
					.limit(MAX_QUEUE_IDS)
					.collect(Collectors.joining(","));
			if (!joined.isEmpty()) {
				queue = "&queue=" + URLEncoder.encode(joined, StandardCharsets.UTF_8);
			}
		}
		return getJson("/rotor/station/user:onyourwave/tracks?settings2=true" + queue).thenApply(root -> {
			List<MusicTrack> tracks = new ArrayList<>();
			JsonObject result = child(root, "result");
			JsonArray sequence = result == null ? null : result.getAsJsonArray("sequence");
			if (sequence != null) {
				for (JsonElement element : sequence) {
					MusicTrack track = mapTrack(child(obj(element), "track"));
					if (track != null) {
						tracks.add(track);
					}
				}
			}
			return tracks;
		});
	}

	// ---------------------------------------------------------------- лайки, отзывы, библиотека

	/** id пользователя: нужен для лайков и плейлистов. */
	public CompletableFuture<String> userId() {
		if (!uid.isEmpty()) {
			return CompletableFuture.completedFuture(uid);
		}
		return getJson("/account/status").thenApply(root -> {
			String value = str(child(child(root, "result"), "account"), "uid", "");
			if (!value.isEmpty()) {
				uid = value;
			}
			return value;
		});
	}

	/** Ставит или снимает «Мне нравится» в сервисе. */
	public CompletableFuture<Void> setLiked(String trackId, boolean liked) {
		return userId().thenCompose(id -> {
			if (id.isEmpty()) {
				return CompletableFuture.failedFuture(new IOException("Не удалось определить аккаунт"));
			}
			String action = liked ? "add-multiple" : "remove";
			String body = "track-ids=" + URLEncoder.encode(trackId, StandardCharsets.UTF_8);
			return post("/users/" + id + "/likes/tracks/" + action, body, "application/x-www-form-urlencoded")
					.thenApply(root -> null);
		});
	}

	/**
	 * Отзыв для «Моей волны»: на нём модель подбора учится. Без отзывов волна
	 * играет одно и то же, поэтому начала, концы и пропуски треков отправляем.
	 */
	public CompletableFuture<Void> feedback(String event, String trackId, double playedSeconds) {
		JsonObject body = new JsonObject();
		body.addProperty("event", event);
		if (trackId != null && !trackId.isEmpty()) {
			body.addProperty("trackId", trackId);
		}
		body.addProperty("timestamp", Instant.now().toString());
		body.addProperty("totalPlayedSeconds", Math.max(0, Math.round(playedSeconds)));
		return post("/rotor/station/user:onyourwave/feedback", body.toString(), "application/json")
				.thenApply(root -> null);
	}

	/** Плейлисты пользователя. */
	public CompletableFuture<List<Playlist>> playlists() {
		return userId().thenCompose(id -> getJson("/users/" + id + "/playlists/list")).thenApply(root -> {
			List<Playlist> list = new ArrayList<>();
			JsonArray result = root.getAsJsonArray("result");
			if (result != null) {
				for (JsonElement element : result) {
					JsonObject playlist = obj(element);
					String kind = str(playlist, "kind", "");
					if (kind.isEmpty()) {
						continue;
					}
					list.add(new Playlist(kind, str(playlist, "title", "Плейлист"), intOf(playlist, "trackCount", 0)));
				}
			}
			return list;
		});
	}

	/** Треки плейлиста по его kind. */
	public CompletableFuture<List<MusicTrack>> playlistTracks(String playlistId) {
		return userId().thenCompose(id -> getJson("/users/" + id + "/playlists/" + playlistId)).thenApply(root -> {
			List<MusicTrack> tracks = new ArrayList<>();
			JsonObject result = child(root, "result");
			JsonArray items = result == null ? null : result.getAsJsonArray("tracks");
			if (items != null) {
				for (JsonElement element : items) {
					MusicTrack track = mapTrack(child(obj(element), "track"));
					if (track != null) {
						tracks.add(track);
					}
				}
			}
			return tracks;
		});
	}

	/** Сервисное «Мне нравится»: сначала id, потом полные треки одним запросом. */
	public CompletableFuture<List<MusicTrack>> likedTracks() {
		return userId().thenCompose(id -> getJson("/users/" + id + "/likes/tracks")).thenCompose(root -> {
			List<String> ids = new ArrayList<>();
			JsonObject library = child(child(root, "result"), "library");
			JsonArray items = library == null ? null : library.getAsJsonArray("tracks");
			if (items != null) {
				for (JsonElement element : items) {
					String id2 = str(obj(element), "id", "");
					if (!id2.isEmpty()) {
						ids.add(id2);
					}
				}
			}
			return ids.isEmpty() ? CompletableFuture.completedFuture(List.<MusicTrack>of()) : resolveTracks(ids);
		});
	}

	/** Сколько id отправлять за раз: длинный список просто не влезает в URL. */
	private static final int TRACK_BATCH = 100;

	private CompletableFuture<List<MusicTrack>> resolveTracks(List<String> ids) {
		// сервис ждёт id только через запятую: с «:» он отвечает 400
		// «Parameters requirements are not met», поэтому список идёт пачками
		List<CompletableFuture<List<MusicTrack>>> pages = new ArrayList<>();
		for (int from = 0; from < ids.size(); from += TRACK_BATCH) {
			List<String> chunk = ids.subList(from, Math.min(ids.size(), from + TRACK_BATCH));
			String joined = URLEncoder.encode(String.join(",", chunk), StandardCharsets.UTF_8);
			pages.add(getJson("/tracks?track-ids=" + joined).thenApply(root -> {
				List<MusicTrack> tracks = new ArrayList<>();
				JsonArray result = root.getAsJsonArray("result");
				if (result != null) {
					for (JsonElement element : result) {
						MusicTrack track = mapTrack(obj(element));
						if (track != null) {
							tracks.add(track);
						}
					}
				}
				return tracks;
			}));
		}
		if (pages.isEmpty()) {
			return CompletableFuture.completedFuture(List.of());
		}
		return CompletableFuture.allOf(pages.toArray(new CompletableFuture<?>[0])).thenApply(ignored -> {
			List<MusicTrack> tracks = new ArrayList<>();
			for (CompletableFuture<List<MusicTrack>> page : pages) {
				tracks.addAll(page.join());
			}
			return tracks;
		});
	}

	// ---------------------------------------------------------------- скачивание

	/** Скачивает трек целиком в память (обычно 3-10 МБ). */
	public CompletableFuture<byte[]> download(String trackId) {
		return resolveStreamUrl(trackId).thenCompose(url -> {
			HttpRequest request = HttpRequest.newBuilder(URI.create(url))
					.header("User-Agent", USER_AGENT)
					.timeout(Duration.ofMinutes(2))
					.GET()
					.build();
			return http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()).thenApply(response -> {
				if (response.statusCode() / 100 != 2) {
					throw new CompletionException(new IOException("Не удалось скачать трек: HTTP " + response.statusCode()));
				}
				return response.body();
			});
		});
	}

	private CompletableFuture<String> resolveStreamUrl(String trackId) {
		return fileInfoUrl(trackId, "lossless")
				.thenCompose(url -> url != null ? CompletableFuture.completedFuture(url) : fileInfoUrl(trackId, "nq"))
				.thenCompose(url -> url != null ? CompletableFuture.completedFuture(url) : previewUrl(trackId))
				.thenCompose(url -> url != null ? CompletableFuture.completedFuture(url) : legacyStreamUrl(trackId))
				.thenApply(url -> {
					if (url == null) {
						throw new CompletionException(new IOException(
								"Сервис не выдал ссылку на поток. Проверь токен и подписку Plus."));
					}
					return url;
				});
	}

	/** Полноценный поток (превью за успех не считаем). */
	private CompletableFuture<String> fileInfoUrl(String trackId, String quality) {
		String path = signedFileInfoPath(trackId, quality);

		CompletableFuture<String> webAttempt = getJsonWeb(path)
				.thenApply(root -> fullUrlOrNull(downloadInfo(root)))
				.exceptionally(error -> null);

		return webAttempt.thenCompose(url -> {
			if (url != null) {
				return CompletableFuture.completedFuture(url);
			}
			return getJson(path)
					.thenApply(root -> fullUrlOrNull(downloadInfo(root)))
					.exceptionally(error -> null);
		});
	}

	/** Последний шанс для гостя: короткое превью трека. */
	private CompletableFuture<String> previewUrl(String trackId) {
		String path = signedFileInfoPath(trackId, "nq");
		return getJsonWeb(path)
				.<String>thenApply(root -> streamUrl(downloadInfo(root)))
				.exceptionally(error -> null);
	}

	private String signedFileInfoPath(String trackId, String quality) {
		long ts = Instant.now().getEpochSecond();
		String codecs = "mp3";
		String signature = sign(ts + trackId + quality + codecs + "raw");
		return "/get-file-info?ts=" + ts
				+ "&trackId=" + trackId
				+ "&quality=" + quality
				+ "&codecs=" + codecs
				+ "&transports=raw"
				+ "&sign=" + signature;
	}

	/** Старый путь для старых клиентов: download-info + /get-mp3/. */
	private CompletableFuture<String> legacyStreamUrl(String trackId) {
		return getJson("/tracks/" + trackId + "/download-info").thenCompose(root -> {
			JsonElement result = root.get("result");
			if (result == null || !result.isJsonArray()) {
				return CompletableFuture.completedFuture(null);
			}

			String bestUrl = null;
			int bestBitrate = -1;
			for (JsonElement element : result.getAsJsonArray()) {
				JsonObject info = obj(element);
				if (info == null || !"mp3".equals(str(info, "codec", ""))) {
					continue;
				}
				int bitrate = intOf(info, "bitrateInKbps", intOf(info, "bitrate", 0));
				String url = str(info, "downloadInfoUrl", "");
				if (!url.isEmpty() && bitrate > bestBitrate) {
					bestUrl = url;
					bestBitrate = bitrate;
				}
			}
			if (bestUrl == null) {
				return CompletableFuture.completedFuture(null);
			}

			HttpRequest request = HttpRequest.newBuilder(URI.create(bestUrl))
					.header("User-Agent", USER_AGENT)
					.timeout(Duration.ofSeconds(30))
					.GET()
					.build();
			return http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
					.thenApply(response -> buildLegacyUrl(response.body()));
		}).exceptionally(error -> null);
	}

	private static String buildLegacyUrl(String xml) {
		String host = tag(xml, "host");
		String path = tag(xml, "path");
		String ts = tag(xml, "ts");
		String signature = tag(xml, "s");
		if (host.isEmpty() || path.isEmpty() || ts.isEmpty() || signature.isEmpty()) {
			return null;
		}
		return "https://" + host + "/get-mp3/" + signature + "/" + ts + path;
	}

	private static JsonObject downloadInfo(JsonObject root) {
		JsonObject nested = child(child(root, "result"), "downloadInfo");
		return nested != null ? nested : child(root, "downloadInfo");
	}

	private static String fullUrlOrNull(JsonObject info) {
		if (info == null || str(info, "quality", "").contains("preview")) {
			return null;
		}
		return streamUrl(info);
	}

	private static String streamUrl(JsonObject info) {
		if (info == null) {
			return null;
		}
		String codec = str(info, "codec", "");
		if (!codec.isEmpty() && !codec.startsWith("mp3")) {
			return null; // этот формат наш декодер не осилит
		}
		String url = str(info, "url", "");
		if (url.isEmpty()) {
			JsonArray urls = info.getAsJsonArray("urls");
			if (urls != null && !urls.isEmpty()) {
				url = urls.get(0).getAsString();
			}
		}
		return url.isEmpty() ? null : url;
	}

	private static String sign(String data) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(SIGN_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			String encoded = Base64.getEncoder().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
			return encoded.replace("=", "");
		} catch (Exception error) {
			throw new IllegalStateException("Не удалось подписать запрос потока", error);
		}
	}

	// ---------------------------------------------------------------- HTTP/JSON

	private CompletableFuture<JsonObject> getJson(String path) {
		return send(request(path, false));
	}

	private CompletableFuture<JsonObject> getJsonWeb(String path) {
		return send(request(path, true));
	}

	private CompletableFuture<JsonObject> send(HttpRequest request) {
		return http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
				.thenApply(response -> {
					if (response.statusCode() / 100 != 2) {
						throw new CompletionException(new IOException(
								describe(response.statusCode(), response.body())));
					}
					JsonElement parsed = JsonParser.parseString(response.body());
					return parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
				});
	}

	/** POST с телом (лайки и отзывы волны). */
	private CompletableFuture<JsonObject> post(String path, String body, String contentType) {
		return send(baseRequest(path)
				.header("Content-Type", contentType)
				.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
				.build());
	}

	private HttpRequest.Builder baseRequest(String path) {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(BASE + path))
				.header("Accept", "application/json")
				.header("Accept-Language", "ru")
				.header("User-Agent", USER_AGENT)
				.header("X-Requested-With", "XMLHttpRequest")
				.header("X-Yandex-Music-Client", ANDROID_CLIENT)
				.timeout(Duration.ofSeconds(30));
		if (hasToken()) {
			builder.header("Authorization", "OAuth " + token);
		}
		return builder;
	}

	private HttpRequest request(String path, boolean webProfile) {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(BASE + path))
				.header("Accept", "application/json")
				.header("Accept-Language", "ru")
				.header("User-Agent", USER_AGENT)
				.header("X-Requested-With", "XMLHttpRequest")
				.timeout(Duration.ofSeconds(30))
				.GET();

		if (webProfile) {
			builder.header("X-Yandex-Music-Client", WEB_CLIENT)
					.header("Origin", "https://music.yandex.ru")
					.header("Referer", "https://music.yandex.ru/")
					.header("x-yandex-music-without-invocation-info", "1");
		} else {
			builder.header("X-Yandex-Music-Client", ANDROID_CLIENT);
		}

		if (hasToken()) {
			builder.header("Authorization", "OAuth " + token);
		}
		return builder.build();
	}

	/** К ответу сервиса добавляем его собственное пояснение — если оно есть. */
	private static String describe(int status, String body) {
		String reason = detail(body);
		String text = describe(status);
		return reason.isEmpty() ? text : text + " (" + reason + ")";
	}

	/** Текст ошибки из тела ответа: сервис кладёт его в error.message. */
	private static String detail(String body) {
		if (body == null || body.isBlank()) {
			return "";
		}
		try {
			JsonObject error = child(JsonParser.parseString(body).getAsJsonObject(), "error");
			return str(error, "message", "").trim();
		} catch (RuntimeException ignored) {
			return "";
		}
	}

	private static String describe(int status) {
		return switch (status) {
			case 401 -> "Токен не принят (401). Скопируй токен целиком и без лишних пробелов.";
			case 403 -> "Доступ запрещён (403). Обычно это значит, что нужна подписка Plus.";
			case 404 -> "Сервис ответил 404: такого трека больше нет.";
			default -> "Сервис ответил HTTP " + status;
		};
	}

	static MusicTrack mapTrack(JsonObject track) {
		if (track == null) {
			return null;
		}
		if (track.has("available") && !track.get("available").getAsBoolean()) {
			return null;
		}
		String id = str(track, "id", str(track, "realId", ""));
		if (id.isEmpty()) {
			return null;
		}

		String albumId = "";
		JsonArray albums = track.getAsJsonArray("albums");
		if (albums != null && !albums.isEmpty()) {
			albumId = str(obj(albums.get(0)), "id", "");
		} else {
			albumId = str(child(track, "album"), "id", "");
		}

		List<String> artists = new ArrayList<>();
		JsonArray artistArray = track.getAsJsonArray("artists");
		if (artistArray != null) {
			for (JsonElement element : artistArray) {
				String name = str(obj(element), "name", "");
				if (!name.isEmpty()) {
					artists.add(name);
				}
			}
		}

		long duration = track.has("durationMs") ? track.get("durationMs").getAsLong() : 0L;
		return new MusicTrack("yandex", id, albumId, str(track, "title", "Без названия"),
				String.join(", ", artists), duration, coverUrl(track, albums));
	}

	/** Ссылка на обложку альбома в размере для HUD. */
	private static String coverUrl(JsonObject track, JsonArray albums) {
		String uri = "";
		if (albums != null && !albums.isEmpty()) {
			uri = str(obj(albums.get(0)), "coverUri", "");
		}
		if (uri.isEmpty()) {
			uri = str(track, "coverUri", "");
		}
		if (uri.isEmpty()) {
			return "";
		}
		if (uri.contains("%%")) {
			uri = uri.replace("%%", "400x400");
		}
		// Сервис отдаёт и «//host/...», и «host/...», и «/get-music-content/...».
		if (uri.startsWith("//")) {
			return "https:" + uri;
		}
		if (uri.startsWith("/")) {
			return "https://avatars.yandex.net" + uri;
		}
		return uri.startsWith("http") ? uri : "https://" + uri;
	}

	private static JsonObject obj(JsonElement element) {
		return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
	}

	private static JsonObject child(JsonObject parent, String key) {
		return parent == null ? null : obj(parent.get(key));
	}

	private static String str(JsonObject object, String key, String fallback) {
		if (object == null || !object.has(key)) {
			return fallback;
		}
		JsonElement element = object.get(key);
		if (element == null || element.isJsonNull()) {
			return fallback;
		}
		String value = element.getAsString();
		return value.isEmpty() ? fallback : value;
	}

	private static int intOf(JsonObject object, String key, int fallback) {
		if (object == null || !object.has(key)) {
			return fallback;
		}
		try {
			return object.get(key).getAsInt();
		} catch (RuntimeException ignored) {
			return fallback;
		}
	}

	private static String tag(String xml, String name) {
		Matcher matcher = Pattern.compile("<" + name + ">(.*?)</" + name + ">", Pattern.DOTALL).matcher(xml);
		return matcher.find() ? matcher.group(1) : "";
	}
}
