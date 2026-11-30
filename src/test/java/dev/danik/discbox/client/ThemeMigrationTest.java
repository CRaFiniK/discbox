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
	void previousDarkDefaultsMoveToFenni() {
		Theme.load(palette(0xACADD4, 0x0E1117, 0x424751, 0xE9ECF2, 0x0E1117));
		assertEquals(0x4FC3F7, Theme.get(Theme.ACCENT_KEY));
		assertEquals(0x161A22, Theme.get(Theme.BG_KEY));
		assertEquals(0x222935, Theme.get(Theme.BUTTON_KEY));
		assertEquals(0xEEF6FD, Theme.get(Theme.TEXT_KEY));
		assertEquals(0x0F1319, Theme.get(Theme.HUD_KEY));
		assertEquals("fenni", Theme.presetId());
		assertFalse(Theme.light());
	}

	@Test
	void previousLightDefaultsMoveToSnow() {
		Theme.load(palette(0x44519B, 0xC6C6C6, 0x6F6F6F, 0x3F3F3F, 0xC6C6C6));
		assertEquals(0x1477B8, Theme.get(Theme.ACCENT_KEY));
		assertEquals(0xF6F9FC, Theme.get(Theme.BG_KEY));
		assertEquals(0xD3DDE8, Theme.get(Theme.BUTTON_KEY));
		assertEquals(0x0F1B2A, Theme.get(Theme.TEXT_KEY));
		assertEquals(0xF0F4F9, Theme.get(Theme.HUD_KEY));
		assertEquals("snow", Theme.presetId());
		assertTrue(Theme.light());
	}

	@Test
	void customColourIsKept() {
		Theme.load(palette(0xFF0000, 0xEEF1F9, 0x57617A, 0x0E1729, 0xFFFFFF));
		assertEquals(0xFF0000, Theme.get(Theme.ACCENT_KEY));
	}

	@Test
	void gtaMovesToGraphite() {
		Theme.load(palette(0xFFB2C6, 0x111114, 0x2A2233, 0xFFF6F8, 0x15151F));
		assertEquals(0x8AB4F8, Theme.get(Theme.ACCENT_KEY));
		assertEquals(0x18181A, Theme.get(Theme.BG_KEY));
		assertEquals("graphite", Theme.presetId());
		assertFalse(Theme.light());
	}

	@Test
	void emptyConfigStartsOnFenni() {
		Theme.load(new HashMap<>());
		assertEquals(0x4FC3F7, Theme.get(Theme.ACCENT_KEY));
		assertEquals("fenni", Theme.presetId());
		assertFalse(Theme.light());
	}

	@Test
	void savedSnowPaletteStaysSnow() {
		Theme.load(palette(0x1477B8, 0xF6F9FC, 0xD3DDE8, 0x0F1B2A, 0xF0F4F9));
		assertEquals(0x1477B8, Theme.get(Theme.ACCENT_KEY));
		assertEquals("snow", Theme.presetId());
		assertTrue(Theme.light());
	}
}
