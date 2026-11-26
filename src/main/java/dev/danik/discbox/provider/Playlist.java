package dev.danik.discbox.provider;

/**
 * Плейлист сервиса в не зависящем от него виде.
 *
 * @param id         идентификатор плейлиста внутри сервиса
 * @param title      название
 * @param trackCount сколько в нём треков (0 — сервис не сообщил)
 */
public record Playlist(String id, String title, int trackCount) {
}
