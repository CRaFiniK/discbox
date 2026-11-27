package dev.danik.discbox.provider.vk;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.danik.discbox.provider.MusicTrack;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VkApiParseTest {
	private static JsonObject json(String text) {
		return JsonParser.parseString(text).getAsJsonObject();
	}

	@Test
	void mapsAudioWithAccessKeyAlbumAndCover() {
		MusicTrack track = VkApi.map(json("""
				{"owner_id": 42, "id": 777, "access_key": "abc",
				 "title": "Трек", "artist": "Артист", "duration": 183,
				 "album": {"id": 5, "thumb": {"photo_600": "https://img/600.jpg"}}}
				"""));
		assertNotNull(track);
		assertEquals(VkMusicProvider.ID, track.providerId());
		assertEquals("42_777_abc", track.id());
		assertEquals("5", track.albumId());
		assertEquals("Трек", track.title());
		assertEquals("Артист", track.artists());
		assertEquals(183000, track.durationMs());
		assertEquals("https://img/600.jpg", track.artworkUrl());
	}

	@Test
	void mapsAudioWithoutAccessKeyAndCover() {
		MusicTrack track = VkApi.map(json("{\"owner_id\": -1, \"id\": 9, \"title\": \"x\"}"));
		assertNotNull(track);
		assertEquals("-1_9", track.id());
		assertEquals("", track.albumId());
		assertEquals("", track.artists());
		assertEquals("", track.artworkUrl());
	}

	@Test
	void skipsAudioWithoutOwnerOrId() {
		assertNull(VkApi.map(json("{\"id\": 9}")));
		assertNull(VkApi.map(json("{\"owner_id\": 1}")));
		assertNull(VkApi.map(null));
	}

	@Test
	void explainsKnownErrorCodes() {
		IOException noScope = VkApi.apiError(json("{\"error_code\": 200, \"error_msg\": \"Access denied\"}"));
		assertTrue(noScope.getMessage().contains("audio"));
		assertTrue(noScope.getMessage().contains("Access denied"));

		IOException badToken = VkApi.apiError(json("{\"error_code\": 5}"));
		assertTrue(badToken.getMessage().contains("Токен"));
		assertTrue(VkApi.apiError(json("{\"error_code\": 9999}")).getMessage().contains("9999"));
	}
}
