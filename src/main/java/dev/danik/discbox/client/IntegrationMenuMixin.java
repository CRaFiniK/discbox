package dev.danik.discbox.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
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
 * Кнопка «Музыка» в меню IntegrationMod: публичного API для своих вкладок у
 * мода нет, поэтому встаём следующим пунктом в его левое меню.
 *
 * <p>Место не задано числами: мод сам регистрирует вкладки через свой
 * {@code click(x1, y1, x2, y2, действие)}, и мы запоминаем их прямоугольники,
 * а на отрисовке продолжаем ту же колонку под последней вкладкой. Если вкладок
 * не увидели, места до аватара нет или поля экрана другие — кнопка просто не
 * рисуется.</p>
 *
 * <p>Меню IntegrationMod рисуется в матрице, сжатой на {@code zoom}, а курсор
 * для попаданий делится на него же; поэтому кнопку рисуем до
 * {@code popMatrix()} и считаем её попадания в тех же координатах.</p>
 */
@Mixin(targets = "com.fennecdevteam.integrationmod.ModMenu$MenuScreen")
abstract class IntegrationMenuMixin {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	/** Отступ вкладок от левого края панели: по нему и узнаём колонку меню. */
	private static final int SIDEBAR_PAD = 6;
	/** Сколько пикселей снизу панели занято аватаром: под ним кнопку не ставим. */
	private static final int AVATAR_H = 28;

	/** ox, oy, ph и zoom их экрана; null — другая версия меню. */
	private static Field[] fields;
	private static boolean failed;
	private static boolean warned;

	/** Прямоугольник последней вкладки и шаг между вкладками этого кадра. */
	private int tabLeft = Integer.MIN_VALUE;
	private int tabRight;
	private int tabBottom;
	private int tabHeight;
	private int tabStep;
	private int lastTop = Integer.MIN_VALUE;

	/** Вкладки мод регистрирует этим же методом: ловим их прямоугольники. */
	@Inject(method = "click", at = @At("HEAD"), require = 0)
	private void discbox$rememberTab(int x1, int y1, int x2, int y2, Runnable action, CallbackInfo info) {
		Panel panel = panel();
		if (panel == null || x1 != panel.x() + SIDEBAR_PAD || y2 <= y1) {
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

	/** Рисуем внутри их матрицы: иначе при zoom != 1 кнопка уедет и уменьшится. */
	@Inject(method = "extractRenderState", at = @At(value = "INVOKE",
			target = "Lorg/joml/Matrix3x2fStack;popMatrix()Lorg/joml/Matrix3x2f;",
			shift = At.Shift.BEFORE), require = 0)
	private void discbox$drawMusicTab(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta,
			CallbackInfo info) {
		Panel panel = panel();
		if (panel == null) {
			return;
		}
		int top = tabTop(panel);
		if (top == Integer.MIN_VALUE) {
			return;
		}
		int width = tabRight - tabLeft;
		boolean hover = inside(mouseX / panel.zoom(), mouseY / panel.zoom(), tabLeft, top, width, tabHeight);
		Theme.panel(graphics, tabLeft, top, width, tabHeight, hover ? Theme.BTN_HOVER : Theme.BTN,
				hover ? Theme.ACCENT : Theme.BORDER);
		Font font = Minecraft.getInstance().font;
		graphics.text(font, Text.tr("discbox.integration.music"), tabLeft + SIDEBAR_PAD, top + tabHeight / 3,
				hover ? Theme.ACCENT : Theme.TEXT);
	}

	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true, require = 0)
	private void discbox$clickMusicTab(MouseButtonEvent event, boolean doubleClick,
			CallbackInfoReturnable<Boolean> result) {
		Panel panel = panel();
		if (panel == null || event.button() != 1) {
			return;
		}
		int top = tabTop(panel);
		if (top == Integer.MIN_VALUE) {
			return;
		}
		if (!inside(event.x() / panel.zoom(), event.y() / panel.zoom(), tabLeft, top,
				tabRight - tabLeft, tabHeight)) {
			return;
		}
		DiscboxClient.openPlayer();
		result.setReturnValue(true);
	}

	/** Верх кнопки: сразу под последней вкладкой, но не ниже начала аватара. */
	private int tabTop(Panel panel) {
		if (lastTop == Integer.MIN_VALUE || tabStep <= 0) {
			report("вкладки IntegrationMod не найдены");
			return Integer.MIN_VALUE;
		}
		int top = tabBottom + Math.max(0, tabStep - tabHeight);
		if (top + tabHeight > panel.y() + panel.height() - AVATAR_H) {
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

	/** Панель и зум их экрана: одно чтение отражения на вызов. */
	private Panel panel() {
		if (!ensureFields()) {
			return null;
		}
		try {
			return new Panel(fields[0].getInt(this), fields[1].getInt(this),
					fields[2].getInt(this), fields[3].getFloat(this));
		} catch (IllegalAccessException | RuntimeException error) {
			failed = true;
			return null;
		}
	}

	private boolean ensureFields() {
		if (fields != null) {
			return true;
		}
		if (failed) {
			return false;
		}
		try {
			fields = new Field[]{getClass().getDeclaredField("ox"), getClass().getDeclaredField("oy"),
					getClass().getDeclaredField("ph"), getClass().getDeclaredField("zoom")};
			for (Field field : fields) {
				field.setAccessible(true);
			}
		} catch (ReflectiveOperationException | RuntimeException error) {
			failed = true;
			report("у меню другие поля — " + error.getClass().getSimpleName());
			return false;
		}
		return true;
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}

	/** Левый верх, высота и зум панели меню IntegrationMod. */
	private record Panel(int x, int y, int height, float zoom) {
	}
}
