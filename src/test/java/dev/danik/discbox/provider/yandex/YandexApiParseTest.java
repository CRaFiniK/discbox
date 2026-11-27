package dev.danik.discbox.provider.yandex;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.danik.discbox.provider.MusicTrack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class YandexApiParseTest {
	private static JsonObject json(String text) {
		return JsonParser.parseString(text).getAsJsonObject();
	}

	@Test
	void mapsTrackWithAlbumCoverAndArtists() {
		MusicTrack track = YandexApi.mapTrack(json("""
				{"id": 12345, "title": "Песня", "durationMs": 215000,
				 "artists": [{"name": "Кто-то"}, {"name": "И ещё"}],
				 "albums": [{"id": 77, "coverUri": "avatars.yandex.net/get-music-content/9/%%"}]}
				"""));
		assertNotNull(track);
		assertEquals("yandex", track.providerId());
		assertEquals("12345", track.id());
		assertEquals("77", track.albumId());
		assertEquals("Песня", track.title());
		assertEquals("Кто-то, И ещё", track.artists());
		assertEquals(215000, track.durationMs());
		assertEquals("https://avatars.yandex.net/get-music-content/9/400x400", track.artworkUrl());
	}

	@Test
	void skipsUnavailableAndIdlessTracks() {
		assertNull(YandexApi.mapTrack(json("{\"id\": 1, \"available\": false}")));
		assertNull(YandexApi.mapTrack(json("{\"title\": \"без id\"}")));
		assertNull(YandexApi.mapTrack(null));
	}

	@Test
	void fallsBackToTrackCoverAndSingleAlbumObject() {
		MusicTrack track = YandexApi.mapTrack(json("""
				{"id": "7", "title": "Без альбома", "coverUri": "//avatars.yandex.net/x/%%"}
				"""));
		assertNotNull(track);
		assertEquals("", track.albumId());
		assertEquals("https://avatars.yandex.net/x/400x400", track.artworkUrl());
		assertEquals("", track.artists());
		assertEquals("Без альбома", track.displayLine());
	}
}
