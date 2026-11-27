package dev.danik.discbox.client;

/**
 * Размеры и положение панели экрана.
 *
 * <p>Вынесено из {@link DiscboxScreen}: геометрию панели теперь можно проверить
 * тестом, не поднимая игру. Правило одно — панель ужимается под окно, но
 * никогда не выходит за экран и не наезжает на его край.</p>
 */
final class Layout {
	/** Видимый зазор между панелью и краем окна. */
	static final int MARGIN = 4;

	private Layout() {
	}

	static int panelW(int preferred, int screenWidth) {
		return Math.max(1, Math.min(preferred, screenWidth - MARGIN * 2));
	}

	static int panelH(int preferred, int screenHeight) {
		return Math.max(1, Math.min(preferred, screenHeight - MARGIN * 2));
	}

	static int panelX(int panelWidth, int screenWidth) {
		return Math.max(MARGIN, (screenWidth - panelWidth) / 2);
	}

	static int panelY(int panelHeight, int screenHeight) {
		return Math.max(MARGIN, (screenHeight - panelHeight) / 2);
	}
}
