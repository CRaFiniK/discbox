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
	void frameForSecondsUsesSampleRate() {
		byte[] data = stream(0xFF, 0xFB, 0x90, 0x00);
		// 10 секунд при 38.28125 фрейма в секунду — 383-й фрейм
		assertEquals(383, Mp3.frameForSeconds(data, 10));
		assertEquals(0, Mp3.frameForSeconds(data, 0));
		assertEquals(0, Mp3.frameForSeconds(data, -5));
	}

	@Test
	void ignoresHeaderWithoutNextFrame() {
		// заголовок на 0 обещает фрейм в 120 байт, но на его месте мусор:
		// значит, это случайный синхро-байт, а не поток
		byte[] data = new byte[300];
		data[0] = (byte) 0xFF;
		data[1] = (byte) 0xF3;
		data[2] = (byte) 0x54;
		data[3] = (byte) 0x00;
		data[200] = (byte) 0xFF;
		data[201] = (byte) 0xFB;
		data[202] = (byte) 0x90;
		data[203] = (byte) 0x00;
		assertEquals(38.28125, Mp3.framesPerSecond(data), 1e-6);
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
