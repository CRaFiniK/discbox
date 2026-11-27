package dev.danik.discbox.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Панель ужимается под окно и при любом размере остаётся внутри него. */
class LayoutTest {
	@Test
	void panelKeepsPreferredSizeInBigWindow() {
		assertEquals(400, Layout.panelW(400, 800));
		assertEquals(270, Layout.panelH(270, 600));
		assertEquals(200, Layout.panelX(400, 800));
		assertEquals(165, Layout.panelY(270, 600));
	}

	@Test
	void panelShrinksToSmallWindow() {
		assertEquals(252, Layout.panelW(400, 260));
		assertEquals(32, Layout.panelH(270, 40));
	}

	@Test
	void panelStaysInsideScreen() {
		for (int screen = 1; screen <= 500; screen += 7) {
			int w = Layout.panelW(400, screen);
			int h = Layout.panelH(270, screen);
			int x = Layout.panelX(w, screen);
			int y = Layout.panelY(h, screen);
			assertTrue(w >= 1 && h >= 1, "панель нулевая при окне " + screen);
			assertTrue(x >= 0 && x + w <= Math.max(screen, Layout.MARGIN * 2),
					"панель вышла за окно по X при ширине " + screen);
			assertTrue(y >= 0 && y + h <= Math.max(screen, Layout.MARGIN * 2),
					"панель вышла за окно по Y при высоте " + screen);
		}
	}
}
