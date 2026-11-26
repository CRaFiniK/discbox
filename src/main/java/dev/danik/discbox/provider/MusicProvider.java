package dev.danik.discbox.provider;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Общий контракт музыкального сервиса. Сейчас реализован Яндекс Музыкой;
 * Spotify, VK и любой другой сервис добавляется отдельной реализацией и
 * регистрацией в {@link MusicProviders} — остальной мод менять не нужно.
 */
public interface MusicProvider {
	/** Стабильный идентификатор, например "yandex". */
	String id();

	/** Название для интерфейса. */
	String displayName();

	/** Есть ли уже сохранённый токен. */
	boolean isAuthorized();

	/**
	 * Проверяет и сохраняет токен/учётные данные.
	 *
	 * @return имя аккаунта для отображения
	 */
	CompletableFuture<String> authorize(String credential);

	/** Поиск треков по тексту. */
	CompletableFuture<List<MusicTrack>> search(String query);

	/** Страница поиска; сервисы без пагинации возвращают пустой список дальше первой. */
	default CompletableFuture<List<MusicTrack>> search(String query, int page) {
		return page <= 0 ? search(query) : CompletableFuture.completedFuture(List.of());
	}

	  /** Персональная подборка («Моя волна»). */
	CompletableFuture<List<MusicTrack>> personalWave();

	/**
	 * Следующая порция волны, чтобы музыка шла без остановки. По умолчанию
	 * сервис ничего не догружает и очередь просто играет по кругу.
	 */
	default CompletableFuture<List<MusicTrack>> moreWave(List<MusicTrack> played) {
		return CompletableFuture.completedFuture(List.of());
	}


	/** Готовые байты аудио (MP3) для воспроизведения. */
	CompletableFuture<byte[]> loadAudio(MusicTrack track);

	/**
	 * Ставит/снимает отметку «Мне нравится» в самом сервисе. По умолчанию
	 * сервис ничего не умеет — тогда избранное остаётся локальным.
	 */
	default CompletableFuture<Void> setLiked(MusicTrack track, boolean liked) {
		return CompletableFuture.completedFuture(null);
	}

	/**
	 * Обратная связь для подбора: {@code trackStarted}, {@code trackFinished},
	 * {@code skip}. По умолчанию не отправляется.
	 */
	default CompletableFuture<Void> feedback(String event, MusicTrack track, double playedSeconds) {
		return CompletableFuture.completedFuture(null);
	}

	/** Плейлисты пользователя (первым обычно идёт «Мне нравится»). */
	default CompletableFuture<List<Playlist>> playlists() {
		return CompletableFuture.completedFuture(List.of());
	}

	/** Треки плейлиста по его идентификатору. */
	default CompletableFuture<List<MusicTrack>> playlistTracks(String playlistId) {
		return CompletableFuture.completedFuture(List.of());
	}

	/** Треки из сервисного «Мне нравится». */
	default CompletableFuture<List<MusicTrack>> likedTracks() {
		return CompletableFuture.completedFuture(List.of());
	}
}
