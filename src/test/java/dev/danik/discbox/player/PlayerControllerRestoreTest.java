package dev.danik.discbox.player;

import dev.danik.discbox.provider.MusicTrack;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerControllerRestoreTest {
	private static MusicTrack track(String id) {
		return new MusicTrack("yandex", id, "", "Трек " + id, "", 200000, "");
	}

	@Test
	void restoredQueueKeepsTheSavedSecond() {
		PlayerController player = PlayerController.get();
		player.restore(List.of(track("1"), track("2")), 1, true, 42.5);

		// сохранённое место — это «пауза»: звук начинается только по кнопке,
		// но продолжится ровно с этой секунды
		assertEquals(PlayerController.State.PAUSED, player.state());
		assertEquals(42.5, player.positionSeconds(), 1e-6);
		assertEquals("2", player.current().id());
		assertTrue(player.endless());
	}

	@Test
	void restoredWithoutPositionStaysIdle() {
		PlayerController player = PlayerController.get();
		player.restore(List.of(track("3")), 0, false, 0);

		assertEquals(PlayerController.State.IDLE, player.state());
		assertEquals(0, player.positionSeconds(), 1e-6);
		assertEquals("3", player.current().id());
	}
}
