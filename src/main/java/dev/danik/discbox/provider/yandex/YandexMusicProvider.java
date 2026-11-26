package dev.danik.discbox.provider.yandex;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.provider.Playlist;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Яндекс Музыка: первый провайдер мода. */
public final class YandexMusicProvider implements MusicProvider {
	public static final String ID = "yandex";

	private final YandexApi api = new YandexApi();

	public YandexMusicProvider() {
		String saved = DiscboxConfig.get().tokens.get(ID);
		if (saved != null && !saved.isBlank()) {
			api.setToken(saved);
		}
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Яндекс Музыка";
	}

	@Override
	public boolean isAuthorized() {
		return api.hasToken();
	}

	@Override
	public CompletableFuture<String> authorize(String credential) {
		String token = credential == null ? "" : credential.trim();
		if (token.isEmpty()) {
			return CompletableFuture.failedFuture(new IllegalArgumentException("Токен пустой"));
		}

		api.setToken(token);
		CompletableFuture<String> validation = api.accountName().thenApply(name -> {
			DiscboxConfig config = DiscboxConfig.get();
			config.tokens.put(ID, token);
			config.provider = ID;
			config.save();
			return name;
		});
		validation.whenComplete((name, error) -> {
			if (error != null) {
				api.setToken("");
			}
		});
		return validation;
	}

	@Override
	public CompletableFuture<List<MusicTrack>> search(String query) {
		return api.search(query);
	}

	@Override
	public CompletableFuture<List<MusicTrack>> search(String query, int page) {
		return api.search(query, page);
	}

	@Override
	public CompletableFuture<List<MusicTrack>> personalWave() {
		return api.personalWave();
	}

	@Override
	public CompletableFuture<List<MusicTrack>> moreWave(List<MusicTrack> played) {
		// сервису передаём всю историю: треки из неё он не повторяет
		return api.personalWave(history(played));
	}

	/**
	 * Старт волны тоже передаёт историю: иначе сервис каждый раз отдаёт один и
	 * тот же начальный набор из пяти самых «в ротации» треков.
	 */
	@Override
	public CompletableFuture<List<MusicTrack>> personalWave(List<MusicTrack> avoid) {
		return api.personalWave(history(avoid));
	}

	/** id треков этого сервиса: чужие (VK) сервису передавать нельзя. */
	private static List<String> history(List<MusicTrack> tracks) {
		List<String> ids = new ArrayList<>();
		if (tracks != null) {
			for (MusicTrack track : tracks) {
				if (track != null && ID.equals(track.providerId())) {
					ids.add(track.id());
				}
			}
		}
		return ids;
	}

	@Override
	public CompletableFuture<byte[]> loadAudio(MusicTrack track) {
		return api.download(track.id());
	}

	@Override
	public CompletableFuture<Void> setLiked(MusicTrack track, boolean liked) {
		return api.setLiked(track.id(), liked);
	}

	@Override
	public CompletableFuture<Void> feedback(String event, MusicTrack track, double playedSeconds) {
		return api.feedback(event, track == null ? "" : track.id(), playedSeconds);
	}

	@Override
	public CompletableFuture<List<Playlist>> playlists() {
		return api.playlists();
	}

	@Override
	public CompletableFuture<List<MusicTrack>> playlistTracks(String playlistId) {
		return api.playlistTracks(playlistId);
	}

	@Override
	public CompletableFuture<List<MusicTrack>> likedTracks() {
		return api.likedTracks();
	}
}
