package dev.danik.discbox.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Тайминг перехода между треками. Кроссфейд должен начинаться за N секунд до
 * конца текущего трека и тянуться все эти N секунд: старый трек затухает, а
 * новый всё это время звучит вместе с ним.
 */
class CrossfadeTimingTest {
	private static final float CROSSFADE = 5f;
	/** Длинный трек: 3:20. */
	private static final double DURATION = 200;
	/** Тик клиента — 20 раз в секунду. */
	private static final double TICK = 0.05;
	private static final double SAMPLE_RATE = 44100;
	/** Кадров в блоке JLayer (MP3-фрейм). */
	private static final int BLOCK = 1152;
	/** Громкость из конфига: трек звучит очень тихо — именно тут терялся кроссфейд. */
	private static final float QUIET = 0.039f;

	private static double blockSeconds() {
		return BLOCK / SAMPLE_RATE;
	}

	@Test
	void nextTrackStartsExactlyCrossfadeSecondsBeforeTheEnd() {
		double start = DURATION - CROSSFADE;
		assertFalse(CrossfadeTiming.wantsNext(start - TICK, DURATION, CROSSFADE),
				"за 5.05 с до конца переход ещё не нужен");
		assertTrue(CrossfadeTiming.wantsNext(start, DURATION, CROSSFADE),
				"за 5 с до конца пора начинать следующий трек");
		assertEquals(start, CrossfadeTiming.nextStart(DURATION, CROSSFADE), 1e-9);

		// симуляция тиков плеера: переход срабатывает один раз, на первом тике после порога
		double position = 190;
		double startedAt = -1;
		int starts = 0;
		while (position <= 202) {
			if (startedAt < 0 && CrossfadeTiming.wantsNext(position, DURATION, CROSSFADE)) {
				startedAt = position;
				starts++;
			}
			position += TICK;
		}
		assertEquals(start, startedAt, TICK, "переход на 195-й секунде, а не на 5-й");
		assertEquals(1, starts, "переход не должен повторяться каждый тик");
	}

	@Test
	void crossfadeIsOffWhenSetToZero() {
		assertFalse(CrossfadeTiming.wantsNext(DURATION - 0.01, DURATION, 0f));
		assertFalse(CrossfadeTiming.wantsNext(0, 0, CROSSFADE), "без известной длительности не переключаем");
	}

	@Test
	void quietTrackFadesForTheWholeCrossfadeInsteadOfCutting() {
		double quiet = timeToSilence(QUIET);
		double loud = timeToSilence(1f);
		System.out.printf("затухание: громкость %.3f -> %.2f с, громкость 1.0 -> %.2f с%n", QUIET, quiet, loud);
		assertEquals(CROSSFADE, quiet, 0.05,
				"тихий трек затухает все 5 с; раньше шаг считался от полной шкалы и он обрывался за "
						+ QUIET * CROSSFADE + " с");
		assertEquals(CROSSFADE, loud, 0.05, "длительность затухания не зависит от громкости");
	}

	private static double timeToSilence(float level) {
		Fade fade = new Fade(level);
		fade.retarget(0f, CROSSFADE);
		assertEquals(level, fade.value(), 1e-6, "затухание начинается с текущей громкости, без скачка");
		double elapsed = 0;
		for (int block = 0; block < 1000 && !fade.finished(); block++) {
			fade.advance(BLOCK, SAMPLE_RATE);
			elapsed += blockSeconds();
		}
		assertTrue(fade.finished(), "затухание должно дойти до нуля");
		return elapsed;
	}

	@Test
	void oldTailSoundsTogetherWithTheNextTrackForTheWholeCrossfade() {
		double startNext = DURATION - CROSSFADE;
		Fade oldTrack = new Fade(0.35f);
		oldTrack.retarget(0f, CROSSFADE);
		Fade newTrack = new Fade(0f);
		newTrack.retarget(0.35f, CROSSFADE);

		StringBuilder timeline = new StringBuilder("наложение в переходе:\n  время  старый  новый\n");
		double overlapStart = -1;
		double overlapEnd = -1;
		double elapsed = 0;
		for (int block = 0; block < 240; block++) {
			oldTrack.advance(BLOCK, SAMPLE_RATE);
			newTrack.advance(BLOCK, SAMPLE_RATE);
			elapsed += blockSeconds();
			boolean both = oldTrack.value() > 0.0001f && newTrack.value() > 0.0001f;
			if (both && overlapStart < 0) {
				overlapStart = elapsed;
			}
			if (both) {
				overlapEnd = elapsed;
			}
			if (block % 8 == 0) {
				timeline.append(String.format("  %5.2f  %6.3f  %6.3f%n",
						startNext + elapsed, oldTrack.value(), newTrack.value()));
			}
		}
		System.out.print(timeline);

		assertEquals(startNext, startNext + overlapStart, 0.06, "новый трек вступает сразу, а не через паузу");
		assertEquals(CROSSFADE, overlapEnd, 0.06, "оба трека звучат одновременно все 5 с кроссфейда");
		assertEquals(0f, oldTrack.value(), 1e-6, "старый трек уходит в тишину к самому концу");
		assertEquals(0.35f, newTrack.value(), 1e-6, "к концу кроссфейда новый трек набирает полную громкость");
	}
}
