package dev.danik.discbox.mixin;

import dev.danik.discbox.client.IntegrationChat;
import dev.danik.discbox.client.IntegrationLook;
import dev.danik.discbox.client.IntegrationTab;
import dev.danik.discbox.client.MusicPanel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Field;

/**
 * Музыка в меню IntegrationMod: седьмая вкладка и её содержимое.
 *
 * <p>С установленным модом плеер живёт внутри его меню, а не отдельным окном:
 * вкладка «Музыка» помечает выбранный раздел его же полем {@code tab}, поэтому
 * и открытие по клавише, и возврат работают через него. Место вкладки и
 * прямоугольник контента берутся из его же полей ({@code ox, oy, pw, ph}),
 * масштаб — из {@code zoom}; если поля другие, кнопка просто не рисуется.</p>
 */
@Mixin(targets = "com.fennecdevteam.integrationmod.ModMenu$MenuScreen")
abstract class IntegrationMenuMixin {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	/** Отступ вкладок от края панели: по нему узнаём их колонку. */
	private static final int SIDEBAR_PAD = 6;
	/** Их метрики: сайдбар 116, контент с отступом 13 и сверху 11. */
	private static final int SIDEBAR_W = 116;
	private static final int CONTENT_INSET = 13;
	private static final int CONTENT_TOP = 11;
	private static final int CONTENT_BOTTOM = 8;
	/** Сколько пикселей снизу панели занято аватаром: под ним кнопку не ставим. */
	private static final int AVATAR_H = 28;

	/** Только геометрия: мышь их метод уже переводит в свои координаты сам. */
	private static final String[] FIELD_NAMES = {"ox", "oy", "pw", "ph", "zoom"};
	private static Field[] fields;
	private static boolean failed;
	private static boolean warned;
	private static boolean drawn;

	/** Их поля этого кадра; имена с префиксом — миксин вливает их в чужой класс. */
	private int dx;
	private int dy;
	private int dw;
	private int dh;
	private float dzoom = 1f;

	private final MusicPanel music = new MusicPanel();
	private int tabLeft = Integer.MIN_VALUE;
	private int tabRight;
	private int tabBottom;
	private int tabHeight;
	private int tabStep;
	private int lastTop = Integer.MIN_VALUE;

	/** Вкладки мод регистрирует этим же методом: ловим их прямоугольники. */
	@Inject(method = "click", at = @At("HEAD"), require = 0)
	private void discbox$rememberTab(int x1, int y1, int x2, int y2, Runnable action, CallbackInfo info) {
		if (!read() || x1 != dx + SIDEBAR_PAD || y2 <= y1) {
			return;
		}
		// вкладки идут сверху вниз: верх не больше прежнего — начался новый кадр
		if (lastTop != Integer.MIN_VALUE && y1 <= lastTop) {
			lastTop = Integer.MIN_VALUE;
			tabStep = 0;
		}
		if (lastTop != Integer.MIN_VALUE) {
			tabStep = y1 - lastTop;
		}
		lastTop = y1;
		tabLeft = x1;
		tabRight = x2;
		tabBottom = y2;
		tabHeight = y2 - y1;
	}

	/**
	 * Рисуем после их кадра: хук на каждый {@code popMatrix} повторял панель в чужих
	 * матрицах — отсюда чёрные прямоугольники и уехавшая кнопка. Масштаб применяем
	 * сами, а мышь их метод к этому месту уже перевёл в свои координаты.
	 */
	@Inject(method = "extractRenderState", at = @At("RETURN"), require = 0)
	private void discbox$drawMusic(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta,
			CallbackInfo info) {
		if (!read()) {
			return;
		}
		// тему могли переключить прямо в их настройках: берём её в этом же кадре,
		// чтобы панель не оставалась в старой палитре до следующего тика
		IntegrationLook.tick();
		graphics.pose().pushMatrix();
		graphics.pose().scale(dzoom, dzoom);
		discbox$musicOverlay(graphics, mouseX, mouseY);
		graphics.pose().popMatrix();
	}

	private void discbox$musicOverlay(GuiGraphicsExtractor graphics, double mx, double my) {
		boolean selected = IntegrationLook.tabIs(IntegrationLook.MUSIC_TAB);
		int top = tabTop();
		if (top != Integer.MIN_VALUE) {
			int width = tabRight - tabLeft;
			IntegrationTab.draw(graphics, tabLeft, top, width, tabHeight,
					inside(mx, my, tabLeft, top, width, tabHeight), selected);
			if (!drawn) {
				drawn = true;
				LOGGER.info("discbox: вкладка «Музыка» нарисована в меню IntegrationMod");
			}
		}
		if (selected) {
			// их меню на неизвестной вкладке рисует настройки: закрываем своим фоном
			IntegrationTab.clear(graphics, contentX(), contentY(), contentW(), contentH());
			music.draw(graphics, Minecraft.getInstance().font, contentX(), contentY(),
					contentW(), contentH(), mx, my);
		}
	}

	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true, require = 0)
	private void discbox$clickMusic(MouseButtonEvent event, boolean doubleClick,
			CallbackInfoReturnable<Boolean> result) {
		if (!read()) {
			return;
		}
		double mx = event.x() / dzoom;
		double my = event.y() / dzoom;
		// пункт приглашения в их чате лежит над плашкой «плюса»
		if (IntegrationChat.click(this, mx, my)) {
			result.setReturnValue(true);
			return;
		}
		int top = tabTop();
		if (top != Integer.MIN_VALUE
				&& inside(mx, my, tabLeft, top, tabRight - tabLeft, tabHeight)) {
			IntegrationLook.selectMusicTab();
			result.setReturnValue(true);
			return;
		}
		if (!IntegrationLook.tabIs(IntegrationLook.MUSIC_TAB)) {
			return;
		}
		if (inside(mx, my, contentX(), contentY(), contentW(), contentH())) {
			music.click(mx, my, event.button());
			result.setReturnValue(true);
		}
	}

	/**
	 * Рисуем приглашение после их плашки, чтобы оно легло сверху; геометрия
	 * берётся из этого же вызова — клик ловит её на следующем кадре.
	 */
	@Inject(method = "chat", at = @At("RETURN"), require = 0)
	private void discbox$chatDraw(GuiGraphicsExtractor graphics, int x, int y, int w, int h,
			int mouseX, int mouseY, float partial, CallbackInfo info) {
		if (!read()) {
			return;
		}
		IntegrationChat.layout(x, y, w, h);
		// их chat получает мышь уже пересчитанной в масштаб меню
		IntegrationChat.draw(graphics, this, mouseX, mouseY);
	}

	/** Громкость в панели музыки тянется зажатой мышью. */
	@Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true, require = 0)
	private void discbox$dragMusic(MouseButtonEvent event, double dx, double dy,
			CallbackInfoReturnable<Boolean> result) {
		if (!read() || !IntegrationLook.tabIs(IntegrationLook.MUSIC_TAB)) {
			return;
		}
		if (music.drag(event.x() / dzoom, event.y() / dzoom)) {
			result.setReturnValue(true);
		}
	}

	/** Отпустили мышь — перетаскивание громкости закончилось. */
	@Inject(method = "mouseReleased", at = @At("HEAD"), require = 0)
	private void discbox$releaseMusic(MouseButtonEvent event, CallbackInfoReturnable<Boolean> result) {
		music.releaseDrag();
	}

	@Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true, require = 0)
	private void discbox$scrollMusic(double x, double y, double horizontal, double vertical,
			CallbackInfoReturnable<Boolean> result) {
		if (!read() || !IntegrationLook.tabIs(IntegrationLook.MUSIC_TAB)) {
			return;
		}
		double mx = x / dzoom;
		double my = y / dzoom;
		if (inside(mx, my, contentX(), contentY(), contentW(), contentH())) {
			music.scroll(vertical);
			result.setReturnValue(true);
		}
	}

	@Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true, require = 0)
	private void discbox$keyMusic(KeyEvent event, CallbackInfoReturnable<Boolean> result) {
		if (!read() || !IntegrationLook.tabIs(IntegrationLook.MUSIC_TAB)) {
			return;
		}
		if (music.key(event.key())) {
			result.setReturnValue(true);
		}
	}

	private int contentX() {
		return dx + SIDEBAR_W + CONTENT_INSET;
	}

	private int contentY() {
		return dy + CONTENT_TOP;
	}

	private int contentW() {
		return dw - SIDEBAR_W - 25;
	}

	private int contentH() {
		return dh - CONTENT_TOP - CONTENT_BOTTOM;
	}

	/** Верх кнопки: сразу под последней вкладкой, но не ниже начала аватара. */
	private int tabTop() {
		if (lastTop == Integer.MIN_VALUE || tabStep <= 0) {
			report("вкладки IntegrationMod не найдены");
			return Integer.MIN_VALUE;
		}
		int top = tabBottom + Math.max(0, tabStep - tabHeight);
		if (top + tabHeight > dy + dh - AVATAR_H) {
			report("под вкладками нет места — там аватар");
			return Integer.MIN_VALUE;
		}
		return top;
	}

	private static void report(String reason) {
		if (!warned) {
			warned = true;
			LOGGER.info("discbox: кнопки «Музыка» не будет: {}", reason);
		}
	}

	/** Читает их поля этого кадра; false — меню другой версии. */
	private boolean read() {
		if (fields == null) {
			if (failed) {
				return false;
			}
			try {
				fields = new Field[FIELD_NAMES.length];
				for (int i = 0; i < FIELD_NAMES.length; i++) {
					fields[i] = getClass().getDeclaredField(FIELD_NAMES[i]);
					fields[i].setAccessible(true);
				}
			} catch (ReflectiveOperationException | RuntimeException error) {
				failed = true;
				report("у меню другие поля — " + error.getClass().getSimpleName());
				return false;
			}
		}
		try {
			dx = fields[0].getInt(this);
			dy = fields[1].getInt(this);
			dw = fields[2].getInt(this);
			dh = fields[3].getInt(this);
			dzoom = fields[4].getFloat(this);
			return true;
		} catch (IllegalAccessException | RuntimeException error) {
			failed = true;
			return false;
		}
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}
}
