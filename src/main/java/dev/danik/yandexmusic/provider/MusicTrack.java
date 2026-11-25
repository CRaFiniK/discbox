package dev.danik.yandexmusic.provider;

/**
 * Один трек в не зависящем от сервиса виде.
 *
 * @param providerId сервис, которому принадлежит трек
 * @param id         идентификатор трека внутри сервиса
 * @param albumId    идентификатор альбома (может быть пустым)
 * @param title      название
 * @param artists    исполнители одной строкой
 * @param durationMs длительность в миллисекундах
 */
public record MusicTrack(String providerId, String id, String albumId, String title, String artists, long durationMs) {
	public String durationText() {
		long totalSeconds = Math.max(0, durationMs) / 1000;
		return String.format("%d:%02d", totalSeconds / 60, totalSeconds % 60);
	}

	public String displayLine() {
		return artists.isBlank() ? title : title + " — " + artists;
	}
}
