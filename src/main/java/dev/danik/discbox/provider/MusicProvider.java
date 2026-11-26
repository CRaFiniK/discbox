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

	// ---------------------------------------------------------------- подписи

	/**
	 * Ключи подписей, которые зависят от сервиса. Значения по умолчанию —
	 * формулировки сетевого сервиса с обученной волной (Яндекс Музыка);
	 * VK и локальные файлы переопределяют то, что у них работает иначе.
	 */
	default String waveKey() {
		return "discbox.button.wave";
	}

	/** Подборка загружается. */
	default String waveLoadingKey() {
		return "discbox.wave.loading";
	}

	/** Подборка пришла пустой. */
	default String waveEmptyKey() {
		return "discbox.wave.empty";
	}

	/** Подборка загружена; принимает число треков. */
	default String waveLoadedKey() {
		return "discbox.wave.loaded";
	}

	/** Кнопка библиотеки. */
	default String libraryKey() {
		return "discbox.button.library";
	}

	/** Первая строка библиотеки — то, что сервис считает лайкнутым. */
	default String likedKey() {
		return "discbox.library.liked";
	}

	/** Кнопка строки доступа в шапке. */
	default String credentialKey() {
		return "discbox.button.credentials";
	}

	/** Подпись поля строки доступа. */
	default String credentialFieldKey() {
		return "discbox.field.token";
	}

	/** Сервис ещё не настроен. */
	default String setupKey() {
		return "discbox.need.login";
	}

	/** Заглушка пустого списка треков. */
	default String emptyKey() {
		return "discbox.list.empty";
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
	 * Старт подборки с учётом того, что уже слушали: сервисы с обучаемой волной
	 * без этого отдают один и тот же начальный набор. По умолчанию история
	 * не передаётся.
	 */
	default CompletableFuture<List<MusicTrack>> personalWave(List<MusicTrack> avoid) {
		return personalWave();
	}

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

	/**
	 * Треки первой строки библиотеки: сервисные лайки, а у локальных файлов —
	 * избранное мода, которое хранится на диске.
	 */
	default CompletableFuture<List<MusicTrack>> likedTracks() {
		return CompletableFuture.completedFuture(List.of());
	}
}
