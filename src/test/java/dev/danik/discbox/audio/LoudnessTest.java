package dev.danik.discbox.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LoudnessTest {
	@Test
	void loudTrackIsTurnedDownToTargetPeak() {
		assertEquals(Loudness.TARGET_PEAK, Loudness.gainForPeak(1f), 1e-6);
		assertEquals(0.89f / 0.95f, Loudness.gainForPeak(0.95f), 1e-5);
	}

	@Test
	void quietTrackIsBoostedButNotMoreThanLimit() {
		assertEquals(0.89f / 0.7f, Loudness.gainForPeak(0.7f), 1e-5);
		assertEquals(Loudness.MAX_GAIN, Loudness.gainForPeak(0.2f), 1e-6);
	}

	@Test
	void silenceAndUnmeasuredTracksAreLeftAlone() {
		assertEquals(1f, Loudness.gainForPeak(0f), 1e-6);
		assertEquals(1f, Loudness.gainForPeak(0.005f), 1e-6);
	}
}
