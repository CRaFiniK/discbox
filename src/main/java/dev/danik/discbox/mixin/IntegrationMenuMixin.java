package dev.danik.discbox.mixin;

import dev.danik.discbox.client.IntegrationTab;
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

	/** Снимок их экрана: панель и зум, читаем один раз на вызов. */
	private int panelX;
	private int panelY;
	private int panelHeight;
	private float panelZoom;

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
		if (!readPanel() || x1 != panelX + SIDEBAR_PAD || y2 <= y1) {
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
		if (!readPanel()) {
			return;
		}
		int top = tabTop();
		if (top == Integer.MIN_VALUE) {
			return;
		}
		int width = tabRight - tabLeft;
		boolean hover = inside(mouseX / panelZoom, mouseY / panelZoom, tabLeft, top, width, tabHeight);
		IntegrationTab.draw(graphics, tabLeft, top, width, tabHeight, hover);
	}

	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true, require = 0)
	private void discbox$clickMusicTab(MouseButtonEvent event, boolean doubleClick,
			CallbackInfoReturnable<Boolean> result) {
		if (!readPanel() || event.button() != 1) {
			return;
		}
		int top = tabTop();
		if (top == Integer.MIN_VALUE) {
			return;
		}
		if (!inside(event.x() / panelZoom, event.y() / panelZoom, tabLeft, top,
				tabRight - tabLeft, tabHeight)) {
			return;
		}
		IntegrationTab.open();
		result.setReturnValue(true);
	}

	/** Верх кнопки: сразу под последней вкладкой, но не ниже начала аватара. */
	private int tabTop() {
		if (lastTop == Integer.MIN_VALUE || tabStep <= 0) {
			report("вкладки IntegrationMod не найдены");
			return Integer.MIN_VALUE;
		}
		int top = tabBottom + Math.max(0, tabStep - tabHeight);
		if (top + tabHeight > panelY + panelHeight - AVATAR_H) {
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
	private boolean readPanel() {
		if (!ensureFields()) {
			return false;
		}
		try {
			panelX = fields[0].getInt(this);
			panelY = fields[1].getInt(this);
			panelHeight = fields[2].getInt(this);
			panelZoom = fields[3].getFloat(this);
			return true;
		} catch (IllegalAccessException | RuntimeException error) {
			failed = true;
			return false;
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
}
