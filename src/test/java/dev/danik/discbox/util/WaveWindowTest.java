package dev.danik.discbox.util;

import dev.danik.discbox.provider.MusicTrack;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WaveWindowTest {
	private static List<MusicTrack> queue(int size) {
		List<MusicTrack> tracks = new ArrayList<>(size);
		for (int i = 0; i < size; i++) {
			tracks.add(new MusicTrack("yandex", "id" + i, "", "track" + i, "artist", 1000L));
		}
		return tracks;
	}

	@Test
	void trimsOnlyBehindCurrentTrack() {
		List<MusicTrack> tracks = queue(200);
		MusicTrack playing = tracks.get(199);

		int index = WaveWindow.trim(tracks, 199, 120, 20);

		assertEquals(120, tracks.size());
		assertEquals(119, index);
		assertSame(playing, tracks.get(index));
	}

	@Test
	void keepsSmallQueueUntouched() {
		List<MusicTrack> tracks = queue(10);
		assertEquals(5, WaveWindow.trim(tracks, 5, 120, 20));
		assertEquals(10, tracks.size());
	}

	@Test
	void doesNotTrimWhenNothingBehind() {
		List<MusicTrack> tracks = queue(150);
		// текущий трек в начале: убирать позади нечего
		assertEquals(3, WaveWindow.trim(tracks, 3, 120, 20));
		assertEquals(150, tracks.size());
	}

	@Test
	void neverCutsCloserThanKeepBefore() {
		List<MusicTrack> tracks = queue(200);
		MusicTrack playing = tracks.get(150);

		int index = WaveWindow.trim(tracks, 150, 120, 20);

		// убираем не больше, чем нужно до лимита: 200 - 120 = 80 треков
		assertEquals(120, tracks.size());
		assertEquals(70, index);
		assertSame(playing, tracks.get(index));
		assertTrue(index >= 20);
	}

	@Test
	void trimIsIdempotent() {
		List<MusicTrack> tracks = queue(200);
		int index = WaveWindow.trim(tracks, 199, 120, 20);
		assertEquals(index, WaveWindow.trim(tracks, index, 120, 20));
		assertEquals(120, tracks.size());
	}
}
