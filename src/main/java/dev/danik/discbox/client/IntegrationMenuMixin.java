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
 * не увидели (другая версия меню) — кнопка просто не рисуется.</p>
 */
@Mixin(targets = "com.fennecdevteam.integrationmod.ModMenu$MenuScreen")
abstract class IntegrationMenuMixin {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	/** Отступ вкладок от левого края панели: по нему и узнаём колонку меню. */
	private static final int SIDEBAR_PAD = 6;

	/** Поля панели меню; null — другая версия мода. */
	private static Field[] origin;
	private static boolean unsupported;
	private static boolean noTabsLogged;

	/** Прямоугольник последней вкладки и шаг между вкладками этого кадра. */
	private int tabLeft = Integer.MIN_VALUE;
	private int tabRight;
	private int tabBottom;
	private int tabHeight;
	private int tabStep;
	private int lastTop = Integer.MIN_VALUE;

	@Inject(method = "extractRenderState", at = @At("HEAD"), require = 0)
	private void discbox$resetTabs(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta,
			CallbackInfo info) {
		lastTop = Integer.MIN_VALUE;
		tabStep = 0;
	}

	/** Вкладки мод регистрирует этим же методом: ловим их прямоугольники. */
	@Inject(method = "click", at = @At("HEAD"), require = 0)
	private void discbox$rememberTab(int x1, int y1, int x2, int y2, Runnable action, CallbackInfo info) {
		int ox = origin(0);
		if (ox == Integer.MIN_VALUE || x1 != ox + SIDEBAR_PAD || y2 <= y1) {
			return;
		}
		// вкладки идут одна под другой — разница верхних краёв и есть шаг
		if (lastTop != Integer.MIN_VALUE && y1 > lastTop) {
			tabStep = y1 - lastTop;
		}
		lastTop = y1;
		tabLeft = x1;
		tabRight = x2;
		tabBottom = y2;
		tabHeight = y2 - y1;
	}

	@Inject(method = "extractRenderState", at = @At("TAIL"), require = 0)
	private void discbox$drawMusicTab(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta,
			CallbackInfo info) {
		int top = tabTop();
		if (top == Integer.MIN_VALUE) {
			return;
		}
		int width = tabRight - tabLeft;
		boolean hover = inside(mouseX, mouseY, tabLeft, top, width, tabHeight);
		Theme.panel(graphics, tabLeft, top, width, tabHeight, hover ? Theme.BTN_HOVER : Theme.BTN,
				hover ? Theme.ACCENT : Theme.BORDER);
		Font font = Minecraft.getInstance().font;
		graphics.text(font, Text.tr("discbox.integration.music"), tabLeft + SIDEBAR_PAD, top + tabHeight / 3,
				hover ? Theme.ACCENT : Theme.TEXT);
	}

	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true, require = 0)
	private void discbox$clickMusicTab(MouseButtonEvent event, boolean doubleClick,
			CallbackInfoReturnable<Boolean> result) {
		if (event.button() != 1) {
			return;
		}
		int top = tabTop();
		if (top == Integer.MIN_VALUE) {
			return;
		}
		if (!inside(event.x(), event.y(), tabLeft, top, tabRight - tabLeft, tabHeight)) {
			return;
		}
		DiscboxClient.openPlayer();
		result.setReturnValue(true);
	}

	/** Верх кнопки: сразу под последней вкладкой, с тем же зазором. */
	private int tabTop() {
		if (lastTop == Integer.MIN_VALUE || tabStep <= 0) {
			if (!noTabsLogged) {
				noTabsLogged = true;
				LOGGER.info("discbox: вкладки IntegrationMod не найдены — кнопки «Музыка» не будет");
			}
			return Integer.MIN_VALUE;
		}
		return tabBottom + Math.max(0, tabStep - tabHeight);
	}

	/** Левый верхний угол панели меню IntegrationMod. */
	private int origin(int index) {
		if (unsupported) {
			return Integer.MIN_VALUE;
		}
		if (origin == null) {
			try {
				Field[] fields = {getClass().getDeclaredField("ox"), getClass().getDeclaredField("oy")};
				fields[0].setAccessible(true);
				fields[1].setAccessible(true);
				origin = fields;
			} catch (ReflectiveOperationException | RuntimeException error) {
				unsupported = true;
				LOGGER.warn("discbox: у меню IntegrationMod нет полей ox/oy — интеграция отключена", error);
				return Integer.MIN_VALUE;
			}
		}
		try {
			return origin[index].getInt(this);
		} catch (IllegalAccessException | RuntimeException error) {
			unsupported = true;
			return Integer.MIN_VALUE;
		}
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}
}
