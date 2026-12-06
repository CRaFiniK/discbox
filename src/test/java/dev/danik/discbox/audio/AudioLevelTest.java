package dev.danik.discbox.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioLevelTest {
	private static final double RATE = 44100;
	/** Произвольная точка отсчёта: время передаём явно, без ожиданий в тесте. */
	private static final long AT = 1_000_000_000L;

	@Test
	void silenceGivesZeroLevels() {
		AudioLevel level = new AudioLevel();
		short[] block = new short[2048];
		level.analyze(block, 0, block.length, 1, RATE, AT);
		for (int band = 0; band < AudioLevel.BANDS; band++) {
			assertEquals(0f, level.level(band, AT), 1e-6, "полоса " + band);
		}
	}

	@Test
	void lowToneLiftsLowBandMoreThanHigh() {
		AudioLevel level = new AudioLevel();
		short[] block = sine(120, 0.9);
		level.analyze(block, 0, block.length, 1, RATE, AT);
		float low = level.level(0, AT);
		float high = level.level(3, AT);
		assertTrue(low > 0.5f, "низ должен подняться, вышло " + low);
		assertTrue(high < low * 0.6f, "верх должен быть заметно ниже низа: " + high + " против " + low);
	}

	@Test
	void highToneLiftsHighBandMoreThanLow() {
		AudioLevel level = new AudioLevel();
		short[] block = sine(8000, 0.9);
		level.analyze(block, 0, block.length, 1, RATE, AT);
		float low = level.level(0, AT);
		float high = level.level(3, AT);
		assertTrue(high > 0.5f, "верх должен подняться, вышло " + high);
		assertTrue(low < high * 0.6f, "низ должен быть заметно ниже верха: " + low + " против " + high);
	}

	@Test
	void stereoIsDownmixedAndMeasured() {
		AudioLevel mono = new AudioLevel();
		short[] one = sine(1000, 0.8);
		mono.analyze(one, 0, one.length, 1, RATE, AT);

		AudioLevel stereo = new AudioLevel();
		short[] two = new short[one.length * 2];
		for (int frame = 0; frame < one.length; frame++) {
			two[frame * 2] = one[frame];
			two[frame * 2 + 1] = one[frame];
		}
		stereo.analyze(two, 0, two.length, 2, RATE, AT);

		assertEquals(mono.level(1, AT), stereo.level(1, AT), 0.02f);
	}

	@Test
	void levelsFallAfterPauseAndReachZero() {
		AudioLevel level = new AudioLevel();
		short[] block = sine(1000, 0.9);
		level.analyze(block, 0, block.length, 1, RATE, AT);
		float playing = level.level(1, AT);
		assertTrue(playing > 0.5f, "во время звука столбик поднят: " + playing);

		// блоков больше нет: уровень тает по времени, а не висит
		float quarter = level.level(1, AT + 250_000_000L);
		assertTrue(quarter < playing, "через 0.25 с ниже: " + quarter + " против " + playing);
		assertEquals(0f, level.level(1, AT + 2_000_000_000L), 1e-6);
	}

	private static short[] sine(double frequency, double amplitude) {
		short[] samples = new short[4096];
		for (int index = 0; index < samples.length; index++) {
			samples[index] = (short) Math.round(Math.sin(2 * Math.PI * frequency * index / RATE)
					* amplitude * Short.MAX_VALUE);
		}
		return samples;
	}
}
