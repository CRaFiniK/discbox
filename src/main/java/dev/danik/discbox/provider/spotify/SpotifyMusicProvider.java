package dev.danik.discbox.provider.spotify;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.provider.Playlist;
import net.minecraft.client.resources.language.I18n;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Spotify: библиотека и каталог по OAuth-токену самого игрока.
 *
 * <p>Ключ доступа к API — {@code client_id} приложения, которое игрок создаёт
 * у себя в Spotify Dashboard: секрет не нужен, вход идёт по PKCE через браузер.
 * Звук здесь не загружается: Spotify Web API не отдаёт поток, его подключит
 * следующий шаг (внешний yt-dlp на машине хоста).</p>
 */
public final class SpotifyMusicProvider implements MusicProvider {
	public static final String ID = "spotify";
	/** Сколько треков в «волне»: больше всё равно не нужно, очередь догружается. */
	private static final int WAVE_SIZE = 50;

	private final SpotifyAuth auth = new SpotifyAuth();
	private final SpotifyApi api = new SpotifyApi(auth);

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Spotify";
	}

	/** В поле вводится client_id, а не токен: так и подписываем кнопку и поле. */
	@Override
	public String credentialKey() {
		return "discbox.button.spotify.credentials";
	}

	@Override
	public String credentialFieldKey() {
		return "discbox.field.client.id";
	}

	@Override
	public String setupKey() {
		return "discbox.need.spotify";
	}

	@Override
	public String waveKey() {
		return "discbox.button.spotify.wave";
	}

	@Override
	public String waveLoadingKey() {
		return "discbox.wave.spotify.loading";
	}

	@Override
	public String waveEmptyKey() {
		return "discbox.wave.spotify.empty";
	}

	@Override
	public String waveLoadedKey() {
		return "discbox.wave.spotify.loaded";
	}

	@Override
	public String likedKey() {
		return "discbox.library.spotify.liked";
	}

	/** В поле показываем client_id: по нему игрок правит приложение. */
	@Override
	public String credential() {
		return auth.clientId();
	}

	@Override
	public boolean isAuthorized() {
		return auth.hasToken();
	}

	@Override
	public CompletableFuture<String> authorize(String credential) {
		String clientId = credential == null ? "" : credential.trim();
		if (clientId.isEmpty()) {
			return CompletableFuture.failedFuture(new IllegalArgumentException(I18n.get("discbox.spotify.noclient")));
		}
		// вход идёт в браузере: будущее завершится, когда Spotify вернёт код
		return auth.login(clientId)
				.thenApply(ignored -> {
					// вход сохраняем сразу: даже если /me не ответит, логиниться заново не нужно
					DiscboxConfig config = DiscboxConfig.get();
					config.spotifyClientId = clientId;
					config.tokens.put(ID, auth.refreshToken());
					config.provider = ID;
					config.save();
					return clientId;
				})
				// имя аккаунта — отдельный запрос: доступ к API в dev mode может быть закрыт
				.thenCompose(saved -> api.accountName());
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
	 * Рекомендаций новым приложениям Spotify не выдаёт, поэтому подборка —
	 * перемешанные лайки: волна не обещает больше, чем сервис реально умеет.
	 */
	@Override
	public CompletableFuture<List<MusicTrack>> personalWave() {
		return api.likedTracks().thenApply(tracks -> {
			List<MusicTrack> shuffled = new ArrayList<>(tracks);
			Collections.shuffle(shuffled, ThreadLocalRandom.current());
			return shuffled.size() > WAVE_SIZE ? new ArrayList<>(shuffled.subList(0, WAVE_SIZE)) : shuffled;
		});
	}

	@Override
	public CompletableFuture<byte[]> loadAudio(MusicTrack track) {
		// Spotify Web API не отдаёт аудиопоток: звук подключается отдельным шагом
		return CompletableFuture.failedFuture(new IllegalStateException(I18n.get("discbox.spotify.no.audio")));
	}

	@Override
	public CompletableFuture<Void> setLiked(MusicTrack track, boolean liked) {
		return api.setLiked(track.id(), liked);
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
