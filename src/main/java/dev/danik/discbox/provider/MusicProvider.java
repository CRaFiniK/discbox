package dev.danik.discbox.provider;

import dev.danik.discbox.config.DiscboxConfig;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Общий контракт музыкального сервиса: Яндекс Музыка, VK Музыка и локальные
 * файлы — отдельные реализации, зарегистрированные в {@link MusicProviders}.
 * Остальной мод работает только через этот интерфейс, поэтому новый сервис
 * не требует правок плеера и экранов.
 */
public interface MusicProvider {
	/** Стабильный идентификатор, например "yandex". */
	String id();

	/** Название для интерфейса (если нет языкового ключа). */
	String displayName();

	/**
	 * Языковой ключ названия для интерфейса. По умолчанию собирается из id,
	 * поэтому новый сервис достаточно назвать {@code discbox.provider.<id>}.
	 */
	default String displayKey() {
		return "discbox.provider." + id();
	}

	/** Есть ли уже сохранённые учётные данные (токен или папка с музыкой). */
	boolean isAuthorized();

	/**
	 * Проверяет и сохраняет токен/учётные данные.
	 *
	 * @return подпись для интерфейса (имя аккаунта или путь к папке)
	 */
	CompletableFuture<String> authorize(String credential);

	/** Что показать в поле ввода: сохранённый токен или путь к папке. */
	default String credential() {
		String saved = DiscboxConfig.get().tokens.get(id());
		return saved == null ? "" : saved;
	}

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
	 * Класть ли скачанный трек в дисковый кэш. Локальные файлы уже лежат на
	 * диске, поэтому копировать их в кэш бессмысленно.
	 */
	default boolean cacheAudio() {
		return true;
	}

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
