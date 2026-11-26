package dev.danik.discbox.provider.vk;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.provider.Playlist;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** VK Музыка: второй сервис мода, работает по пользовательскому токену. */
public final class VkMusicProvider implements MusicProvider {
	public static final String ID = "vk";

	private final VkApi api = new VkApi();

	public VkMusicProvider() {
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
		return "VK Музыка";
	}

	// ---------------------------------------------------------------- подписи

	/** VK отдаёт рекомендации без обучения на скипах — волной это называть нельзя. */
	@Override
	public String waveKey() {
		return "discbox.button.vk.wave";
	}

	@Override
	public String waveLoadingKey() {
		return "discbox.wave.vk.loading";
	}

	@Override
	public String waveEmptyKey() {
		return "discbox.wave.vk.empty";
	}

	@Override
	public String waveLoadedKey() {
		return "discbox.wave.vk.loaded";
	}

	/** Первая строка библиотеки — вся музыка из VK, а не отдельный список лайков. */
	@Override
	public String likedKey() {
		return "discbox.library.vk.liked";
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
		return api.search(query, 0);
	}

	@Override
	public CompletableFuture<List<MusicTrack>> search(String query, int page) {
		return api.search(query, page);
	}

	/**
	 * Волна VK — рекомендации. Если сервис их не отдал (у токена нет права
	 * audio или подборка пуста), играем «мою музыку» вперемешку.
	 */
	@Override
	public CompletableFuture<List<MusicTrack>> personalWave() {
		return api.recommendations(VkApi.PAGE).thenCompose(tracks -> {
			if (!tracks.isEmpty()) {
				return CompletableFuture.completedFuture(tracks);
			}
			return shuffledLibrary();
		}).exceptionally(error -> null).thenCompose(tracks -> tracks == null ? shuffledLibrary()
				: CompletableFuture.completedFuture(tracks));
	}

	@Override
	public CompletableFuture<List<MusicTrack>> moreWave(List<MusicTrack> played) {
		return personalWave();
	}

	private CompletableFuture<List<MusicTrack>> shuffledLibrary() {
		return api.library(0, VkApi.PAGE).thenApply(tracks -> {
			List<MusicTrack> copy = new ArrayList<>(tracks);
			Collections.shuffle(copy);
			return copy;
		});
	}

	@Override
	public CompletableFuture<byte[]> loadAudio(MusicTrack track) {
		return api.download(track);
	}

	@Override
	public CompletableFuture<Void> setLiked(MusicTrack track, boolean liked) {
		return api.setLiked(track, liked);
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
		return api.library(0, 200);
	}
}
