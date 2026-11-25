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
}
