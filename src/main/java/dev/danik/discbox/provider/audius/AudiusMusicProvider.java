package dev.danik.discbox.provider.audius;

import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicTrack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Audius: музыка сообщества без подписки и без ключей — вход не нужен вовсе.
 *
 * <p>У сервиса нет личных плейлистов и лайков под нашим токеном, поэтому
 * библиотека пустая, а «Моя волна» — общий trending, из которого убираются уже
 * сыгранные треки.</p>
 */
public final class AudiusMusicProvider implements MusicProvider {
	public static final String ID = "audius";
	/** Сколько треков просим у trending за раз. */
	private static final int WAVE_SIZE = 30;

	private final AudiusApi api = new AudiusApi();

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Audius";
	}

	/** Ключей нет: сервис доступен сразу после выбора. */
	@Override
	public boolean isAuthorized() {
		return true;
	}

	@Override
	public CompletableFuture<String> authorize(String credential) {
		return CompletableFuture.completedFuture("Audius");
	}

	@Override
	public CompletableFuture<List<MusicTrack>> search(String query) {
		return api.search(query, 0);
	}

	@Override
	public CompletableFuture<List<MusicTrack>> search(String query, int page) {
		return api.search(query, page);
	}

	@Override
	public CompletableFuture<List<MusicTrack>> personalWave() {
		return api.trending(0, WAVE_SIZE);
	}

	/**
	 * Догрузка волны: берём следующий кусок trending и выбрасываем то, что уже
	 * играло — иначе подборка повторяла бы сама себя.
	 */
	@Override
	public CompletableFuture<List<MusicTrack>> moreWave(List<MusicTrack> played) {
		Set<String> seen = new HashSet<>();
		int count = 0;
		if (played != null) {
			for (MusicTrack track : played) {
				if (track != null && ID.equals(track.providerId()) && seen.add(track.id())) {
					count++;
				}
			}
		}
		return api.trending(count, WAVE_SIZE).thenApply(tracks -> {
			List<MusicTrack> fresh = new ArrayList<>();
			for (MusicTrack track : tracks) {
				if (seen.add(track.id())) {
					fresh.add(track);
				}
			}
			return List.copyOf(fresh);
		});
	}

	@Override
	public CompletableFuture<byte[]> loadAudio(MusicTrack track) {
		return api.download(track.id());
	}
}
