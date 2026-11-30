package dev.danik.discbox.client;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Миграция сохранённых палитр на новые пресеты IntegrationMod. */
class ThemeMigrationTest {
	private static Map<String, Integer> palette(int accent, int bg, int button, int text, int hud) {
		Map<String, Integer> map = new HashMap<>();
		map.put(Theme.ACCENT_KEY, accent);
		map.put(Theme.BG_KEY, bg);
		map.put(Theme.BUTTON_KEY, button);
		map.put(Theme.TEXT_KEY, text);
		map.put(Theme.HUD_KEY, hud);
		return map;
	}

	@Test
	void previousDarkDefaultsMoveToNewDark() {
		Theme.load(palette(0xACADD4, 0x0E1117, 0x424751, 0xE9ECF2, 0x0E1117));
		assertEquals(0x6366F1, Theme.get(Theme.ACCENT_KEY));
		assertEquals(0x0B1120, Theme.get(Theme.BG_KEY));
		assertEquals(0x1F2B47, Theme.get(Theme.BUTTON_KEY));
		assertEquals(0xE8ECF6, Theme.get(Theme.TEXT_KEY));
		assertEquals(0x101828, Theme.get(Theme.HUD_KEY));
		assertFalse(Theme.light());
	}

	@Test
	void previousLightDefaultsMoveToNewLight() {
		Theme.load(palette(0x44519B, 0xC6C6C6, 0x6F6F6F, 0x3F3F3F, 0xC6C6C6));
		assertEquals(0x4F46E5, Theme.get(Theme.ACCENT_KEY));
		assertEquals(0xEEF1F9, Theme.get(Theme.BG_KEY));
		assertEquals(0x57617A, Theme.get(Theme.BUTTON_KEY));
		assertEquals(0x0E1729, Theme.get(Theme.TEXT_KEY));
		assertEquals(0xFFFFFF, Theme.get(Theme.HUD_KEY));
		assertTrue(Theme.light());
	}

	@Test
	void customColourIsKept() {
		Theme.load(palette(0xFF0000, 0xEEF1F9, 0x57617A, 0x0E1729, 0xFFFFFF));
		assertEquals(0xFF0000, Theme.get(Theme.ACCENT_KEY));
	}

	@Test
	void gtaSurvivesReload() {
		Theme.load(palette(0xFFB2C6, 0x111114, 0x2A2233, 0xFFF6F8, 0x15151F));
		assertEquals(0xFFB2C6, Theme.get(Theme.ACCENT_KEY));
		assertEquals(0x111114, Theme.get(Theme.BG_KEY));
		assertFalse(Theme.light());
	}

	@Test
	void emptyConfigStartsOnNewDark() {
		Theme.load(new HashMap<>());
		assertEquals(0x6366F1, Theme.get(Theme.ACCENT_KEY));
		assertFalse(Theme.light());
	}

	@Test
	void newLightStaysLight() {
		Theme.load(palette(0x4F46E5, 0xEEF1F9, 0x57617A, 0x0E1729, 0xFFFFFF));
		assertEquals(0x4F46E5, Theme.get(Theme.ACCENT_KEY));
		assertTrue(Theme.light());
	}
}
