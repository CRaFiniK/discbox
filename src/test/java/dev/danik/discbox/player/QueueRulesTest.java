package dev.danik.discbox.player;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueueRulesTest {
	@Test
	void playsNextTrackInOrder() {
		assertEquals(QueueRules.Step.PLAY,
				QueueRules.advance(false, false, 5, false, Repeat.ALL, false));
		assertEquals(3, QueueRules.nextIndex(2, 5, false));
	}

	@Test
	void wrapsAroundWithRepeatAll() {
		assertEquals(0, QueueRules.nextIndex(4, 5, false));
		assertEquals(QueueRules.Step.PLAY,
				QueueRules.advance(true, true, 5, false, Repeat.ALL, false));
	}

	@Test
	void stopsAtTheEndWhenRepeatIsOff() {
		assertEquals(QueueRules.Step.STOP,
				QueueRules.advance(true, true, 5, false, Repeat.OFF, false));
	}

	@Test
	void repeatOffDoesNotStopWhileTracksRemain() {
		assertEquals(QueueRules.Step.PLAY,
				QueueRules.advance(true, false, 5, false, Repeat.OFF, false));
	}

	@Test
	void repeatOneRestartsOnlyOnAutomaticAdvance() {
		// кнопка «следующий» должна работать и при повторе одного трека
		assertEquals(QueueRules.Step.RESTART,
				QueueRules.advance(true, false, 5, false, Repeat.ONE, false));
		assertEquals(QueueRules.Step.PLAY,
				QueueRules.advance(false, false, 5, false, Repeat.ONE, false));
	}

	@Test
	void waveAsksForMoreInsteadOfStopping() {
		assertEquals(QueueRules.Step.GROW,
				QueueRules.advance(true, true, 5, true, Repeat.OFF, false));
	}

	@Test
	void emptyQueueDoesNothing() {
		assertEquals(QueueRules.Step.NONE,
				QueueRules.advance(true, true, 0, true, Repeat.ALL, false));
	}

	@Test
	void shuffleNeverStopsAndNeverRepeatsTheSameIndex() {
		assertEquals(QueueRules.Step.PLAY,
				QueueRules.advance(true, true, 5, false, Repeat.OFF, true));
		for (int i = 0; i < 200; i++) {
			int next = QueueRules.nextIndex(2, 5, true);
			assertNotEquals(2, next);
			assertTrue(next >= 0 && next < 5);
		}
	}

	@Test
	void previousGoesBackAndWraps() {
		assertEquals(1, QueueRules.previousIndex(2, 5, false));
		assertEquals(4, QueueRules.previousIndex(0, 5, false));
		assertEquals(0, QueueRules.previousIndex(0, 1, false));
	}

	@Test
	void otherIndexStaysInRangeForSingleton() {
		assertEquals(0, QueueRules.otherIndex(0, 1, new Random(1)));
	}

	@Test
	void repeatParsingFallsBackToAll() {
		assertEquals(Repeat.ONE, Repeat.parse(" one "));
		assertEquals(Repeat.OFF, Repeat.parse("OFF"));
		assertEquals(Repeat.ALL, Repeat.parse("неизвестно"));
		assertEquals(Repeat.ALL, Repeat.parse(null));
	}
}
