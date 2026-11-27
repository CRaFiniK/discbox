package dev.danik.discbox.provider.spotify;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.provider.Playlist;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
 * Клиент Spotify Web API: каталог, библиотека и лайки. Звука здесь нет —
 * поток берётся отдельно (см. следующий шаг с yt-dlp).
 */
final class SpotifyApi {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	private static final String BASE = "https://api.spotify.com/v1";
	/** В dev mode поиск отдаёт не больше 10 результатов за запрос. */
	private static final int SEARCH_LIMIT = 10;
	private static final int PAGE = 50;
	/** 5 * 50 = 250 последних лайков: больше за один заход дёргать незачем. */
	private static final int LIKED_PAGES = 5;
	/** Плейлист режем на 300 треках. */
	private static final int PLAYLIST_PAGES = 3;
	private static final int PLAYLIST_PAGE = 100;

	private final SpotifyAuth auth;
	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(15))
			.build();

	SpotifyApi(SpotifyAuth auth) {
		this.auth = auth;
	}

	/** Имя аккаунта для подписи после входа. */
	CompletableFuture<String> accountName() {
		return request("GET", "/me", null, true).thenApply(json -> {
			String name = SpotifyAuth.text(json, "display_name");
			return name.isBlank() ? SpotifyAuth.text(json, "id") : name;
		});
	}

	CompletableFuture<List<MusicTrack>> search(String query, int page) {
		String text = query == null ? "" : query.trim();
		if (text.isEmpty()) {
			return CompletableFuture.completedFuture(List.of());
		}
		int safePage = Math.max(0, page);
		String path = "/search?type=track&limit=" + SEARCH_LIMIT
				+ "&offset=" + safePage * SEARCH_LIMIT
				+ "&q=" + encode(text);
		return request("GET", path, null, true).thenApply(root ->
				root.has("tracks") && root.get("tracks").isJsonObject()
						? page(root.getAsJsonObject("tracks"), false)
						: List.<MusicTrack>of());
	}

	CompletableFuture<List<MusicTrack>> likedTracks() {
		return likedPage(0, new ArrayList<>());
	}

	/** Лайки листаются страницами по 50: один запрос их все не отдаёт. */
	private CompletableFuture<List<MusicTrack>> likedPage(int index, List<MusicTrack> collected) {
		if (index >= LIKED_PAGES) {
			return CompletableFuture.completedFuture(collected);
		}
		String path = "/me/tracks?limit=" + PAGE + "&offset=" + index * PAGE;
		return request("GET", path, null, true).thenCompose(root -> {
			List<MusicTrack> tracks = page(root, true);
			if (tracks.isEmpty()) {
				return CompletableFuture.completedFuture(collected);
			}
			collected.addAll(tracks);
			return likedPage(index + 1, collected);
		});
	}

	CompletableFuture<List<Playlist>> playlists() {
		return request("GET", "/me/playlists?limit=" + PAGE, null, true).thenApply(root -> {
			List<Playlist> out = new ArrayList<>();
			for (JsonElement element : items(root)) {
				if (!element.isJsonObject()) {
					continue;
				}
				JsonObject json = element.getAsJsonObject();
				String id = SpotifyAuth.text(json, "id");
				if (id.isBlank()) {
					continue;
				}
				int count = 0;
				if (json.has("tracks") && json.get("tracks").isJsonObject()) {
					JsonObject tracks = json.getAsJsonObject("tracks");
					if (tracks.has("total") && !tracks.get("total").isJsonNull()) {
						count = tracks.get("total").getAsInt();
					}
				}
				out.add(new Playlist(id, SpotifyAuth.text(json, "name"), count));
			}
			return out;
		});
	}

	CompletableFuture<List<MusicTrack>> playlistTracks(String playlistId) {
		if (playlistId == null || !playlistId.matches("[A-Za-z0-9]+")) {
			return CompletableFuture.failedFuture(new IllegalArgumentException("Некорректный id плейлиста Spotify"));
		}
		return playlistPage(playlistId, 0, new ArrayList<>());
	}

	private CompletableFuture<List<MusicTrack>> playlistPage(String id, int index, List<MusicTrack> collected) {
		if (index >= PLAYLIST_PAGES) {
			return CompletableFuture.completedFuture(collected);
		}
		String path = "/playlists/" + id + "/tracks?limit=" + PLAYLIST_PAGE + "&offset=" + index * PLAYLIST_PAGE;
		return request("GET", path, null, true).thenCompose(root -> {
			List<MusicTrack> tracks = page(root, true);
			if (tracks.isEmpty()) {
				return CompletableFuture.completedFuture(collected);
			}
			collected.addAll(tracks);
			return playlistPage(id, index + 1, collected);
		});
	}

	/** Сохранить или убрать трек в «Мне нравится» Spotify. */
	CompletableFuture<Void> setLiked(String trackId, boolean liked) {
		if (trackId == null || !trackId.matches("[A-Za-z0-9]+")) {
			return CompletableFuture.failedFuture(new IllegalArgumentException("Некорректный id трека Spotify"));
		}
		String body = "{\"ids\":[\"" + trackId + "\"]}";
		return request(liked ? "PUT" : "DELETE", "/me/tracks", body, true).thenApply(json -> null);
	}

	// ---------------------------------------------------------------- запросы

	private CompletableFuture<JsonObject> request(String method, String path, String body, boolean retry) {
		return auth.accessToken().thenCompose(token -> {
			HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(BASE + path))
					.timeout(Duration.ofSeconds(25))
					.header("Authorization", "Bearer " + token)
					.header("Accept", "application/json");
			if (body == null) {
				builder.method(method, HttpRequest.BodyPublishers.noBody());
			} else {
				builder.header("Content-Type", "application/json");
				builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
			}
			return http.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
					.thenCompose(response -> {
						int status = response.statusCode();
						// access token мог истечь раньше срока — обновляем и повторяем
						if (status == 401 && retry) {
							auth.invalidate();
							return request(method, path, body, false);
						}
						String payload = response.body() == null ? "" : response.body();
						if (status < 200 || status >= 300) {
							LOGGER.warn("discbox: Spotify {} {} -> {} {}", method, path, status, payload);
							return CompletableFuture.<JsonObject>failedFuture(
									new IllegalStateException(SpotifyAuth.errorText(status, payload)));
						}
						if (payload == null || payload.isBlank()) {
							return CompletableFuture.completedFuture(new JsonObject());
						}
						return CompletableFuture.completedFuture(JsonParser.parseString(payload).getAsJsonObject());
					});
		});
	}

	// ---------------------------------------------------------------- разбор

	private static JsonArray items(JsonObject root) {
		return root != null && root.has("items") && root.get("items").isJsonArray()
				? root.getAsJsonArray("items")
				: new JsonArray();
	}

	/**
	 * Треки страницы. В поиске элементы — сами треки, в лайках и плейлистах
	 * каждый элемент обёрнут в {@code {"track": {...}}}.
	 */
	private static List<MusicTrack> page(JsonObject root, boolean nested) {
		List<MusicTrack> out = new ArrayList<>();
		for (JsonElement element : items(root)) {
			if (!element.isJsonObject()) {
				continue;
			}
			JsonObject json = element.getAsJsonObject();
			if (nested) {
				if (!json.has("track") || !json.get("track").isJsonObject()) {
					continue;
				}
				json = json.getAsJsonObject("track");
			}
			MusicTrack track = track(json);
			if (track != null) {
				out.add(track);
			}
		}
		return out;
	}

	private static MusicTrack track(JsonObject json) {
		if (json == null || json.isJsonNull()) {
			return null;
		}
		String id = SpotifyAuth.text(json, "id");
		if (id.isBlank()) {
			return null;
		}
		// подкасты и локальные файлы профиля — не музыка, playlist-элементы их тоже отдают
		String type = SpotifyAuth.text(json, "type");
		if (!type.isBlank() && !"track".equals(type)) {
			return null;
		}
		if (json.has("is_local") && !json.get("is_local").isJsonNull() && json.get("is_local").getAsBoolean()) {
			return null;
		}
		String albumId = "";
		String artwork = "";
		if (json.has("album") && json.get("album").isJsonObject()) {
			JsonObject album = json.getAsJsonObject("album");
			albumId = SpotifyAuth.text(album, "id");
			artwork = artwork(album);
		}
		long duration = json.has("duration_ms") && !json.get("duration_ms").isJsonNull()
				? json.get("duration_ms").getAsLong()
				: 0L;
		return new MusicTrack(SpotifyMusicProvider.ID, id, albumId, SpotifyAuth.text(json, "name"),
				artists(json), duration, artwork);
	}

	/** Spotify отдаёт обложки от большой к маленькой — берём первую. */
	private static String artwork(JsonObject album) {
		if (!album.has("images") || !album.get("images").isJsonArray()) {
			return "";
		}
		JsonArray images = album.getAsJsonArray("images");
		for (JsonElement image : images) {
			if (image.isJsonObject()) {
				String url = SpotifyAuth.text(image.getAsJsonObject(), "url");
				if (!url.isBlank()) {
					return url;
				}
			}
		}
		return "";
	}

	private static String artists(JsonObject json) {
		if (!json.has("artists") || !json.get("artists").isJsonArray()) {
			return "";
		}
		List<String> names = new ArrayList<>();
		for (JsonElement artist : json.getAsJsonArray("artists")) {
			if (artist.isJsonObject()) {
				String name = SpotifyAuth.text(artist.getAsJsonObject(), "name");
				if (!name.isBlank()) {
					names.add(name);
				}
			}
		}
		return String.join(", ", names);
	}

	private static String encode(String value) {
		return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8).replace("+", "%20");
	}
}
