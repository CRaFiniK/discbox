package dev.danik.discbox.provider.vk;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.provider.Playlist;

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
 * Клиент музыкальных методов VK (api.vk.com/method).
 *
 * <p>Работает с пользовательским токеном, у которого есть право {@code audio}:
 * поиск, моя музыка, рекомендации, плейлисты и лайки. Ссылки на MP3 VK выдаёт
 * только методом {@code audio.getById} и привязывает их к IP — поэтому ссылку
 * запрашиваем заново прямо перед скачиванием, а не храним в треке. HLS-потоки
 * ({@code .m3u8}) не подходят: декодер мода умеет только MP3, такие треки
 * пропускаются с понятной ошибкой.</p>
 */
public final class VkApi {
	private static final String BASE = "https://api.vk.com/method/";
	/** Версия API, на которой проверялись аудио-методы. */
	private static final String VERSION = "5.199";
	private static final String USER_AGENT = "Mozilla/5.0 (compatible; DiscboxMod)";
	/** Размер страницы поиска: VK отдаёт заметно больше, но столько влезает в экран. */
	public static final int PAGE = 40;
	/** Порция рекомендаций для догрузки волны (сервис максимум 100). */
	public static final int RECOMMENDATIONS = 50;

	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(15))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	private volatile String token = "";
	/** id текущего пользователя: нужен для «моей музыки» и рекомендаций. */
	private volatile String uid = "";

	public void setToken(String token) {
		this.token = token == null ? "" : token.trim();
		this.uid = "";
	}

	public boolean hasToken() {
		return !token.isEmpty();
	}

	// ---------------------------------------------------------------- аккаунт

	public CompletableFuture<String> accountName() {
		return call("users.get", "fields=first_name,last_name").thenApply(result -> {
			JsonObject user = first(result);
			if (user == null) {
				return "аккаунт";
			}
			String id = str(user, "id", "");
			if (!id.isEmpty()) {
				uid = id;
			}
			String name = (str(user, "first_name", "") + " " + str(user, "last_name", "")).trim();
			return name.isEmpty() ? str(user, "screen_name", "аккаунт") : name;
		});
	}

	public CompletableFuture<String> userId() {
		if (!uid.isEmpty()) {
			return CompletableFuture.completedFuture(uid);
		}
		return accountName().thenApply(name -> uid);
	}

	// ---------------------------------------------------------------- поиск и волна

	public CompletableFuture<List<MusicTrack>> search(String query, int page) {
		int offset = Math.max(0, page) * PAGE;
		return call("audio.search", "q=" + enc(query) + "&count=" + PAGE + "&offset=" + offset + "&auto_complete=1")
				.thenApply(VkApi::tracks);
	}

	/** «Моя музыка» (её же используем как «Мне нравится» сервиса). */
	public CompletableFuture<List<MusicTrack>> library(int offset, int count) {
		return call("audio.get", "count=" + count + "&offset=" + Math.max(0, offset)).thenApply(VkApi::tracks);
	}

	/** Рекомендации — аналог «Моей волны». */
	public CompletableFuture<List<MusicTrack>> recommendations(int count) {
		return recommendations(count, 0, "");
	}

	/**
	 * Рекомендации с продолжением: {@code seed} — трек, от которого сервис
	 * строит подборку, {@code offset} — сколько треков уже забрали. Исключать
	 * сыгранное VK не умеет, поэтому запас отсеивает сам мод.
	 */
	public CompletableFuture<List<MusicTrack>> recommendations(int count, int offset, String seed) {
		return userId().thenCompose(id -> {
			if (id.isEmpty()) {
				throw new CompletionException(new IOException("VK не вернул id аккаунта"));
			}
			String params = "user_id=" + enc(id) + "&count=" + count + "&offset=" + Math.max(0, offset);
			String target = targetAudio(seed);
			if (!target.isEmpty()) {
				params += "&target_audio=" + enc(target);
			}
			return call("audio.getRecommendations", params).thenApply(VkApi::tracks);
		});
	}

	/** {@code target_audio} принимает пару owner_id_audio_id — без access_key. */
	private static String targetAudio(String audioId) {
		String[] parts = splitId(audioId);
		return parts == null ? "" : parts[0] + "_" + parts[1];
	}

	// ---------------------------------------------------------------- плейлисты и лайки

	public CompletableFuture<List<Playlist>> playlists() {
		return call("audio.getPlaylists", "count=100&offset=0").thenApply(result -> {
			List<Playlist> list = new ArrayList<>();
			for (JsonObject item : listOf(result)) {
				String id = str(item, "id", "");
				if (id.isEmpty()) {
					continue;
				}
				list.add(new Playlist(id, str(item, "title", "Плейлист"), intOf(item, "count")));
			}
			return list;
		});
	}

	public CompletableFuture<List<MusicTrack>> playlistTracks(String playlistId) {
		return userId().thenCompose(id -> call("audio.get",
						"owner_id=" + enc(id) + "&album_id=" + enc(playlistId) + "&count=300&offset=0"))
				.thenApply(VkApi::tracks);
	}

	public CompletableFuture<Void> setLiked(MusicTrack track, boolean liked) {
		String[] parts = splitId(track.id());
		if (parts == null) {
			return CompletableFuture.completedFuture(null);
		}
		String params = "owner_id=" + enc(parts[0]) + "&audio_id=" + enc(parts[1])
				+ (parts[2].isEmpty() ? "" : "&access_key=" + enc(parts[2]));
		return call(liked ? "audio.add" : "audio.delete", params).thenApply(result -> null);
	}

	// ---------------------------------------------------------------- скачивание

	public CompletableFuture<byte[]> download(MusicTrack track) {
		return call("audio.getById", "audios=" + enc(track.id())).thenCompose(result -> {
			String url = "";
			for (JsonObject item : listOf(result)) {
				url = str(item, "url", "");
				if (!url.isEmpty()) {
					break;
				}
			}
			if (url.isEmpty()) {
				throw new CompletionException(new IOException(
						"VK не выдал ссылку на этот трек: он скрыт, удалён или нужна подписка"));
			}
			if (url.contains(".m3u8")) {
				throw new CompletionException(new IOException(
						"VK отдал только HLS-поток, а мод умеет играть только MP3"));
			}
			if (url.startsWith("//")) {
				url = "https:" + url;
			}
			HttpRequest request = HttpRequest.newBuilder(URI.create(url))
					.header("User-Agent", USER_AGENT)
					.timeout(Duration.ofMinutes(2))
					.GET()
					.build();
			return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()).thenApply(response -> {
				if (response.statusCode() / 100 != 2) {
					throw new CompletionException(new IOException("Не удалось скачать трек: HTTP " + response.statusCode()));
				}
				return response.body();
			});
		});
	}

	// ---------------------------------------------------------------- HTTP/JSON

	private CompletableFuture<JsonElement> call(String method, String params) {
		if (!hasToken()) {
			return CompletableFuture.failedFuture(new IOException("Сначала войди по токену VK"));
		}
		String url = BASE + method + "?access_token=" + enc(token) + "&v=" + VERSION + "&lang=ru"
				+ (params == null || params.isBlank() ? "" : "&" + params);
		HttpRequest request = HttpRequest.newBuilder(URI.create(url))
				.header("User-Agent", USER_AGENT)
				.header("Accept", "application/json")
				.timeout(Duration.ofSeconds(30))
				.GET()
				.build();
		return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
				.thenApply(response -> {
					JsonElement parsed = JsonParser.parseString(response.body());
					JsonObject root = parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
					JsonObject error = child(root, "error");
					if (error != null) {
						throw new CompletionException(apiError(error));
					}
					JsonElement result = root.get("response");
					if (result == null) {
						throw new CompletionException(new IOException("VK ответил пусто (HTTP " + response.statusCode() + ")"));
					}
					return result;
				});
	}

	private static IOException apiError(JsonObject error) {
		int code = error.has("error_code") ? error.get("error_code").getAsInt() : 0;
		String text = switch (code) {
			case 5 -> "Токен VK не принят — скопируй его целиком";
			case 6 -> "VK: слишком много запросов, подожди немного";
			case 15 -> "VK закрыл доступ к аудио (15)";
			case 200 -> "VK: у токена нет права audio";
			case 201 -> "VK: аудио скрыто владельцем";
			case 203 -> "VK: доступ к аудио закрыт";
			default -> "VK ответил ошибкой " + code;
		};
		String detail = str(error, "error_msg", "");
		return new IOException(detail.isEmpty() ? text : text + " (" + detail + ")");
	}

	// ---------------------------------------------------------------- разбор ответа

	private static List<MusicTrack> tracks(JsonElement result) {
		List<MusicTrack> tracks = new ArrayList<>();
		for (JsonObject item : listOf(result)) {
			MusicTrack track = map(item);
			if (track != null) {
				tracks.add(track);
			}
		}
		return tracks;
	}

	private static MusicTrack map(JsonObject audio) {
		if (audio == null) {
			return null;
		}
		String owner = audio.has("owner_id") ? audio.get("owner_id").getAsString() : "";
		String id = str(audio, "id", "");
		if (owner.isEmpty() || id.isEmpty()) {
			return null;
		}
		String accessKey = str(audio, "access_key", "");
		String trackId = owner + "_" + id + (accessKey.isEmpty() ? "" : "_" + accessKey);

		String albumId = "";
		String cover = "";
		JsonObject album = child(audio, "album");
		if (album != null) {
			albumId = str(album, "id", "");
			JsonObject thumb = child(album, "thumb");
			if (thumb != null) {
				cover = str(thumb, "photo_600", str(thumb, "photo_300", ""));
			}
		}

		long durationMs = audio.has("duration") ? Math.round(audio.get("duration").getAsDouble() * 1000) : 0L;
		return new MusicTrack(VkMusicProvider.ID, trackId, albumId,
				str(audio, "title", "Без названия"), str(audio, "artist", ""), durationMs, cover);
	}

	/** {@code owner_id_audio_id[_access_key]}: access_key бывает буквенным. */
	private static String[] splitId(String id) {
		if (id == null) {
			return null;
		}
		int first = id.indexOf('_');
		if (first <= 0) {
			return null;
		}
		String owner = id.substring(0, first);
		String rest = id.substring(first + 1);
		int second = rest.indexOf('_');
		String audio = second < 0 ? rest : rest.substring(0, second);
		String key = second < 0 ? "" : rest.substring(second + 1);
		if (owner.isEmpty() || audio.isEmpty()) {
			return null;
		}
		return new String[]{owner, audio, key};
	}

	/** Элементы ответа: массив, либо объект с {@code items}. */
	private static List<JsonObject> listOf(JsonElement result) {
		List<JsonObject> items = new ArrayList<>();
		if (result == null) {
			return items;
		}
		JsonElement array = result.isJsonObject() ? result.getAsJsonObject().get("items") : result;
		if (array == null || !array.isJsonArray()) {
			return items;
		}
		for (JsonElement element : array.getAsJsonArray()) {
			JsonObject object = obj(element);
			if (object != null) {
				items.add(object);
			}
		}
		return items;
	}

	private static JsonObject first(JsonElement result) {
		List<JsonObject> items = listOf(result);
		return items.isEmpty() ? null : items.get(0);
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

	private static int intOf(JsonObject object, String key) {
		if (object == null || !object.has(key)) {
			return -1;
		}
		try {
			return object.get(key).getAsInt();
		} catch (RuntimeException ignored) {
			return -1;
		}
	}

	private static String enc(String value) {
		return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
	}
}
