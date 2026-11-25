package dev.danik.yandexmusic.provider.yandex;

import dev.danik.yandexmusic.config.MusicConfig;
import dev.danik.yandexmusic.provider.MusicProvider;
import dev.danik.yandexmusic.provider.MusicTrack;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Яндекс Музыка: первый провайдер мода. */
public final class YandexMusicProvider implements MusicProvider {
	public static final String ID = "yandex";

	private final YandexApi api = new YandexApi();

	public YandexMusicProvider() {
		String saved = MusicConfig.get().tokens.get(ID);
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
			MusicConfig config = MusicConfig.get();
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
	public CompletableFuture<List<MusicTrack>> personalWave() {
		return api.personalWave();
	}

	@Override
	public CompletableFuture<byte[]> loadAudio(MusicTrack track) {
		return api.download(track.id());
	}
}
