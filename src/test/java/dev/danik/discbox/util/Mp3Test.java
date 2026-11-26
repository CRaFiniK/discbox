package dev.danik.discbox.util;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Mp3Test {
	/** Поток с заголовком фрейма в начале и «данными» после него. */
	private static byte[] stream(int b0, int b1, int b2, int b3) {
		byte[] data = new byte[64];
		Arrays.fill(data, (byte) 0);
		data[0] = (byte) b0;
		data[1] = (byte) b1;
		data[2] = (byte) b2;
		data[3] = (byte) b3;
		return data;
	}

	@Test
	void mpeg1At44kHz() {
		// MPEG-1 Layer III, 128 кбит/с, 44100 Гц: 44100 / 1152
		assertEquals(38.28125, Mp3.framesPerSecond(stream(0xFF, 0xFB, 0x90, 0x00)), 1e-6);
	}

	@Test
	void mpeg2At24kHz() {
		// MPEG-2 Layer III, 24000 Гц: 24000 / 576 — вдвое больше фреймов, чем у MPEG-1
		assertEquals(41.666667, Mp3.framesPerSecond(stream(0xFF, 0xF3, 0x54, 0x00)), 1e-5);
	}

	@Test
	void mpeg2_5At11kHz() {
		// MPEG-2.5 Layer III, 11025 Гц: 11025 / 576
		assertEquals(19.140625, Mp3.framesPerSecond(stream(0xFF, 0xE3, 0x50, 0x00)), 1e-6);
	}

	@Test
	void fallsBackWithoutFrameHeader() {
		assertEquals(Mp3.FALLBACK_FRAMES_PER_SECOND, Mp3.framesPerSecond(new byte[256]), 1e-6);
	}

	@Test
	void fallsBackForTooShortData() {
		assertEquals(Mp3.FALLBACK_FRAMES_PER_SECOND, Mp3.framesPerSecond(new byte[]{1, 2, 3}), 1e-6);
		assertEquals(Mp3.FALLBACK_FRAMES_PER_SECOND, Mp3.framesPerSecond(null), 1e-6);
	}

	@Test
	void skipsId3TagBeforeFrame() {
		byte[] data = stream(0xFF, 0xF3, 0x54, 0x00);
		byte[] tagged = new byte[data.length + 16];
		Arrays.fill(tagged, (byte) 0);
		System.arraycopy(data, 0, tagged, 16, data.length);
		assertEquals(41.666667, Mp3.framesPerSecond(tagged), 1e-5);
	}
}
