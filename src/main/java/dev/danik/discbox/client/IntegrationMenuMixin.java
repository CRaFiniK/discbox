package dev.danik.discbox.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Field;

/**
 * Кнопка «Музыка» в меню IntegrationMod: публичного API для своих вкладок у
 * мода нет, поэтому встаём седьмым пунктом в его левое меню — под
 * «Настройками». Левый край панели читаем из его же полей {@code ox/oy} через
 * отражение: если мод обновится и поля переименуют, кнопка просто не появится,
 * а не уронит игру.
 */
@Mixin(targets = "com.fennecdevteam.integrationmod.ModMenu$MenuScreen")
abstract class IntegrationMenuMixin {
	/** Геометрия вкладок IntegrationMod: колонка 116 px, шаг 25, высота 22. */
	private static final int SIDEBAR_W = 116;
	private static final int SIDEBAR_PAD = 6;
	private static final int TAB_H = 22;
	private static final int TAB_STEP = 25;
	/** Сколько вкладок у мода: наша идёт следующей. */
	private static final int TABS = 6;

	/** Поля панели меню; null — другая версия мода. */
	private static Field[] origin;
	private static boolean unsupported;

	@Inject(method = "extractRenderState", at = @At("TAIL"), require = 0)
	private void discbox$drawMusicTab(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta,
			CallbackInfo info) {
		int left = tabLeft();
		int top = tabTop();
		if (left == Integer.MIN_VALUE || top == Integer.MIN_VALUE) {
			return;
		}
		int width = SIDEBAR_W - SIDEBAR_PAD * 2;
		boolean hover = inside(mouseX, mouseY, left, top, width, TAB_H);
		Theme.panel(graphics, left, top, width, TAB_H, hover ? Theme.BTN_HOVER : Theme.BTN,
				hover ? Theme.ACCENT : Theme.BORDER);
		Font font = Minecraft.getInstance().font;
		graphics.text(font, Text.tr("discbox.integration.music"), left + SIDEBAR_PAD, top + 7,
				hover ? Theme.ACCENT : Theme.TEXT);
	}

	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true, require = 0)
	private void discbox$clickMusicTab(MouseButtonEvent event, boolean doubleClick,
			CallbackInfoReturnable<Boolean> result) {
		if (event.button() != 1) {
			return;
		}
		int left = tabLeft();
		int top = tabTop();
		if (left == Integer.MIN_VALUE || top == Integer.MIN_VALUE) {
			return;
		}
		if (!inside(event.x(), event.y(), left, top, SIDEBAR_W - SIDEBAR_PAD * 2, TAB_H)) {
			return;
		}
		DiscboxClient.openPlayer();
		result.setReturnValue(true);
	}

	private int tabLeft() {
		int ox = origin(0);
		return ox == Integer.MIN_VALUE ? ox : ox + SIDEBAR_PAD;
	}

	private int tabTop() {
		int oy = origin(1);
		return oy == Integer.MIN_VALUE ? oy : oy + 8 + TABS * TAB_STEP;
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
