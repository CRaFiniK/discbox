package dev.danik.discbox.client;

import dev.danik.discbox.party.Party;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Приглашение в совместную прослушку из чата IntegrationMod.
 *
 * <p>У них в поле ввода есть «плюс» с приложением файла; мы ставим свой пункт
 * над этой плашкой. Хост по клику начинает раздачу и отправляет в переписку
 * строку с кодом, а получатель подключается сам, когда открывает этот чат и
 * видит свежее приглашение. Их классы читаются отражением: мод необязательный,
 * и без него наш код просто не вызывается.</p>
 */
public final class IntegrationChat {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	/** Их геометрия чата: сайдбар 142, отступ поля ввода 10 и высота 28. */
	private static final int SIDEBAR_W = 142;
	private static final int INPUT_BOX_H = 28;
	private static final int POPUP_W = 170;
	private static final int ITEM_H = 20;
	/** Сколько последних сообщений смотреть и сколько живёт приглашение. */
	private static final int SCAN = 8;
	private static final long INVITE_TTL_MS = 10 * 60 * 1000L;
	/** «Discbox: слушаем вместе — код AB12CD»: код — шесть их символов. */
	private static final Pattern INVITE = Pattern.compile(
			"Discbox.{0,40}?(?<![A-Z2-9])([A-Z2-9]{6})(?![A-Z2-9])", Pattern.DOTALL);

	private static Class<?> chatStore;
	private static Method sendText;
	private static Method messages;
	private static Field modPeer;
	private static Field attach;
	/** Аксессоры записи сообщения: их класс один на всю переписку. */
	private static Class<?> messageType;
	private static Method mineOf;
	private static Method sentOf;
	private static Method textOf;
	private static boolean failed;
	private static boolean warned;

	private static int boxX;
	private static int boxY;
	private static int boxW = -1;
	private static int boxH;
	private static String handledCode = "";

	private IntegrationChat() {
	}

	/** Поле attach ищем у конкретного экрана: класс вложенный, имя может отличаться. */
	public static boolean bind(Object screen) {
		if (screen == null) {
			return false;
		}
		if (attach != null && attach.getDeclaringClass().isInstance(screen)) {
			return true;
		}
		try {
			attach = screen.getClass().getDeclaredField("attach");
			attach.setAccessible(true);
			return true;
		} catch (ReflectiveOperationException | RuntimeException error) {
			attach = null;
			return false;
		}
	}

	/** Их поле {@code attach}: открыта ли плашка с приложением файла. */
	static boolean visible(Object screen) {
		if (!bind(screen) || !prepare() || boxW <= 0) {
			return false;
		}
		try {
			return attach.getBoolean(screen);
		} catch (IllegalAccessException | RuntimeException error) {
			return false;
		}
	}

	/** Прямоугольник чата в их координатах: вызывается из начала их отрисовки. */
	public static void layout(int x, int y, int w, int h) {
		int mx = x + SIDEBAR_W + 1;
		int bx = mx + 10;
		int fy = y + h - INPUT_BOX_H;
		boxX = bx;
		// наш пункт стоит над их плашкой, а не поверх её кнопок
		boxY = fy - 66 - ITEM_H - 1;
		boxW = POPUP_W;
		boxH = ITEM_H;
		// на узком окне плашка залезает на переписку — тогда не рисуем
		if (boxY < y + 37) {
			boxW = -1;
		}
	}

	public static void draw(GuiGraphicsExtractor graphics, Object screen, double mouseX, double mouseY) {
		if (!visible(screen)) {
			return;
		}
		Font font = Minecraft.getInstance().font;
		boolean hover = mouseX >= boxX && mouseX < boxX + boxW
				&& mouseY >= boxY && mouseY < boxY + boxH;
		Theme.panel(graphics, boxX, boxY, boxW, boxH, hover ? Theme.BTN_HOVER : Theme.HEADER,
				hover ? Theme.ACCENT : Theme.BORDER);
		if (hover) {
			graphics.fill(boxX + 1, boxY + 1, boxX + boxW - 1, boxY + boxH - 1,
					Theme.alpha(Theme.ACCENT, 0.14f));
		}
		String label = Text.fit(font, Text.tr("discbox.party.chat.invite"), boxW - 10);
		graphics.text(font, label, boxX + 5, boxY + (boxH - 8) / 2, Theme.TEXT, Theme.shadow());
	}

	/** Клик по нашему пункту: начинаем раздачу и отправляем код в переписку. */
	public static boolean click(Object screen, double mouseX, double mouseY) {
		if (!visible(screen) || mouseX < boxX || mouseX >= boxX + boxW
				|| mouseY < boxY || mouseY >= boxY + boxH) {
			return false;
		}
		String peer = peer();
		if (peer.isEmpty()) {
			return true;
		}
		if (!Party.hosting() || Party.code().isEmpty()) {
			Party.startHosting();
		}
		String code = Party.code();
		if (code.isEmpty()) {
			return true;
		}
		if (send(peer, Text.tr("discbox.party.chat.message", code))) {
			LOGGER.info("discbox: приглашение в чат отправлено, код {}", code);
		}
		close(screen);
		return true;
	}

	/**
	 * Подключение по чужому приглашению: смотрим последние сообщения открытого
	 * чата и присоединяемся, если код свежий и мы ещё ни в чьём сеансе.
	 */
	public static void poll() {
		if (!prepare() || Party.role() != Party.Role.NONE) {
			return;
		}
		String peer = peer();
		if (peer.isEmpty()) {
			return;
		}
		try {
			@SuppressWarnings("unchecked")
			List<Object> list = (List<Object>) messages.invoke(null, peer);
			if (list == null || list.isEmpty()) {
				return;
			}
			long now = System.currentTimeMillis();
			for (int i = list.size() - 1; i >= 0 && i >= list.size() - SCAN; i--) {
				Object message = list.get(i);
				if (mine(message)) {
					continue;
				}
				long sentAt = sent(message);
				if (now - sentAt > INVITE_TTL_MS) {
					break;
				}
				Matcher matcher = INVITE.matcher(text(message));
				if (matcher.find()) {
					String code = matcher.group(1);
					if (!code.equals(handledCode)) {
						handledCode = code;
						Party.connect(code);
						LOGGER.info("discbox: подключение по приглашению из чата, код {}", code);
					}
					return;
				}
			}
		} catch (ReflectiveOperationException | RuntimeException error) {
			warn(error);
		}
	}

	private static boolean send(String peer, String text) {
		try {
			sendText.invoke(null, peer, text);
			return true;
		} catch (ReflectiveOperationException | RuntimeException error) {
			warn(error);
			return false;
		}
	}

	private static void close(Object screen) {
		try {
			attach.setBoolean(screen, false);
		} catch (IllegalAccessException | RuntimeException error) {
			warn(error);
		}
	}

	private static String peer() {
		try {
			String value = (String) modPeer.get(null);
			return value == null ? "" : value;
		} catch (IllegalAccessException | RuntimeException error) {
			warn(error);
			return "";
		}
	}

	private static boolean mine(Object message) {
		try {
			accessors(message.getClass());
			return Boolean.TRUE.equals(mineOf.invoke(message));
		} catch (ReflectiveOperationException | RuntimeException error) {
			return false;
		}
	}

	private static String text(Object message) {
		try {
			accessors(message.getClass());
			Object result = textOf.invoke(message);
			return result instanceof String value ? value : "";
		} catch (ReflectiveOperationException | RuntimeException error) {
			return "";
		}
	}

	private static long sent(Object message) {
		try {
			accessors(message.getClass());
			Object result = sentOf.invoke(message);
			return result instanceof Number num ? num.longValue() : 0L;
		} catch (ReflectiveOperationException | RuntimeException error) {
			return 0L;
		}
	}

	/** Аксессоры записи ищутся один раз: в кадре их зовут на каждое сообщение. */
	private static void accessors(Class<?> type) throws ReflectiveOperationException {
		if (type == messageType) {
			return;
		}
		Method mineMethod = type.getDeclaredMethod("mine");
		Method sentMethod = type.getDeclaredMethod("sent");
		Method textMethod = type.getDeclaredMethod("text");
		mineMethod.setAccessible(true);
		sentMethod.setAccessible(true);
		textMethod.setAccessible(true);
		mineOf = mineMethod;
		sentOf = sentMethod;
		textOf = textMethod;
		messageType = type;
	}

	private static boolean prepare() {
		if (chatStore != null) {
			return true;
		}
		if (failed) {
			return false;
		}
		try {
			chatStore = Class.forName("com.fennecdevteam.integrationmod.ChatStore", false,
					IntegrationChat.class.getClassLoader());
			sendText = chatStore.getDeclaredMethod("sendText", String.class, String.class);
			sendText.setAccessible(true);
			messages = chatStore.getDeclaredMethod("messages", String.class);
			messages.setAccessible(true);
			Class<?> menu = Class.forName("com.fennecdevteam.integrationmod.ModMenu", false,
					IntegrationChat.class.getClassLoader());
			modPeer = menu.getDeclaredField("peer");
			modPeer.setAccessible(true);
			return true;
		} catch (ReflectiveOperationException | RuntimeException error) {
			failed = true;
			warn(error);
			return false;
		}
	}

	private static void warn(Exception error) {
		if (!warned) {
			warned = true;
			LOGGER.info("discbox: чат IntegrationMod без приглашения — {}",
					error.getClass().getSimpleName());
		}
	}
}
