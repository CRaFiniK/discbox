package dev.danik.discbox.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EqualizerTest {
	private static final int RATE = 44100;

	/** Средний квадрат сигнала — по нему сравниваем громкость полос. */
	private static double rms(short[] samples, int from) {
		double sum = 0;
		for (int i = from; i < samples.length; i++) {
			sum += (double) samples[i] * samples[i];
		}
		return Math.sqrt(sum / Math.max(1, samples.length - from));
	}

	private static short[] sine(double hertz, int frames, int delay) {
		short[] samples = new short[frames * 2];
		for (int i = 0; i < frames; i++) {
			short value = (short) Math.round(Math.sin(2 * Math.PI * hertz * i / RATE) * 10000);
			samples[i * 2] = value;
			samples[i * 2 + 1] = value;
		}
		// начальная тишина: фильтру нужно время, чтобы выйти на режим
		for (int i = 0; i < delay * 2; i++) {
			samples[i] = 0;
		}
		return samples;
	}

	@Test
	void flatEquallizerLeavesSamplesUntouched() {
		Equalizer equalizer = new Equalizer();
		Equalizer.Stage stage = equalizer.stage(RATE, 2);
		assertTrue(stage.flat());

		short[] samples = sine(440, 2000, 0);
		short[] copy = samples.clone();
		stage.process(samples, 0, samples.length);
		assertTrue(java.util.Arrays.equals(copy, samples));
	}

	@Test
	void bassBoostRaisesLowFrequencies() {
		Equalizer equalizer = new Equalizer();
		equalizer.set(9f, 0f, 0f);
		Equalizer.Stage stage = equalizer.stage(RATE, 2);

		short[] low = sine(120, 8000, 0);
		double before = rms(low, 4000);
		stage.process(low, 0, low.length);
		double after = rms(low, 4000);

		// +9 дБ — это примерно 2.8 раза по амплитуде
		assertTrue(after / before > 2.0, "низ не усилен: " + (after / before));
	}

	@Test
	void bassBoostDoesNotTouchTheTopEnd() {
		Equalizer equalizer = new Equalizer();
		equalizer.set(12f, 0f, 0f);
		Equalizer.Stage stage = equalizer.stage(RATE, 2);

		short[] high = sine(9000, 8000, 0);
		double before = rms(high, 4000);
		stage.process(high, 0, high.length);
		double after = rms(high, 4000);

		assertTrue(after / before < 1.2, "верх поехал: " + (after / before));
	}

	@Test
	void gainsAreClampedAndVersionChanges() {
		Equalizer equalizer = new Equalizer();
		assertEquals(0, equalizer.version());
		equalizer.set(40f, -40f, 0f);
		assertEquals(Equalizer.MAX_DB, equalizer.low(), 1e-6);
		assertEquals(-Equalizer.MAX_DB, equalizer.mid(), 1e-6);
		assertEquals(1, equalizer.version());
		// то же значение — версия не растёт, линия не пересобирает фильтры зря
		equalizer.set(40f, -40f, 0f);
		assertEquals(1, equalizer.version());
	}
}
