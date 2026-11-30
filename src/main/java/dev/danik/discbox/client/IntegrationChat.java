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
 * строку с кодом, а получатель подключается сам из тика клиента, пока открыт
 * их чат и видно свежее приглашение. Их классы читаются отражением: мод
 * необязательный, и без него наш код просто не вызывается.</p>
 */
public final class IntegrationChat {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	/** Их геометрия чата: сайдбар 142, отступ поля ввода 10 и высота 28. */
	private static final int SIDEBAR_W = 142;
	private static final int INPUT_BOX_H = 28;
	private static final int POPUP_W = 170;
	/** Их выпадающий список: верх на 66 px выше поля, кнопки в 4 px от краёв. */
	private static final int POPUP_TOP = 66;
	private static final int POPUP_PAD = 4;
	/** Высота кнопки в их списке. */
	private static final int ITEM_H = 16;
	/** Сколько последних сообщений смотреть и сколько живёт приглашение. */
	private static final int SCAN = 8;
	private static final long INVITE_TTL_MS = 10 * 60 * 1000L;
	/** Их раздел переписки: подключаемся, только пока он открыт. */
	private static final String CHAT_TAB = "chat";
	/** «Discbox: слушаем вместе — код AB12CD»: код — шесть их символов. */
	private static final Pattern INVITE = Pattern.compile(
			"Discbox.{0,40}?(?<![A-Z2-9])([A-Z2-9]{6})(?![A-Z2-9])", Pattern.DOTALL);

	private static boolean loaded;
	private static boolean failed;
	private static boolean warned;
	private static Class<?> menuScreen;
	private static Method sendText;
	private static Method messages;
	private static Field modPeer;
	private static Field modTab;
	private static Field attach;
	/** Аксессоры записи сообщения: их класс один на всю переписку. */
	private static Class<?> messageType;
	private static Method mineOf;
	private static Method sentOf;
	private static Method textOf;

	private static int boxX;
	private static int boxY;
	private static int boxW = -1;
	private static int boxH;
	private static String handledCode = "";

	private IntegrationChat() {
	}

	/** Прямоугольник чата в их координатах: считается в конце их отрисовки. */
	public static void layout(int x, int y, int w, int h) {
		int mx = x + SIDEBAR_W + 1;
		int bx = mx + 10;
		int fy = y + h - INPUT_BOX_H;
		// наш пункт — первая кнопка их списка: те же поля, высота и ширина
		boxX = bx + POPUP_PAD;
		boxY = fy - POPUP_TOP - POPUP_PAD - ITEM_H;
		boxW = POPUP_W - POPUP_PAD * 2;
		boxH = ITEM_H;
		// на узком окне плашка залезает на переписку — тогда не рисуем
		if (boxY < y + 37) {
			boxW = -1;
		}
	}

	public static void draw(GuiGraphicsExtractor graphics, Object screen, double mouseX, double mouseY) {
		if (boxW <= 0 || !ready() || !open(screen)) {
			return;
		}
		Font font = Minecraft.getInstance().font;
		int px = boxX - POPUP_PAD;
		int py = boxY + boxH + POPUP_PAD;
		// продолжаем их плашку вверх: та же карточка и рамка, без щели между ними
		graphics.fill(px, py - POPUP_PAD - ITEM_H - POPUP_PAD, px + POPUP_W, py, Theme.HEADER);
		graphics.fill(px, py - POPUP_PAD - ITEM_H - POPUP_PAD,
				px + POPUP_W, py - POPUP_PAD - ITEM_H - POPUP_PAD + 1, Theme.BORDER);
		graphics.fill(px, py - POPUP_PAD - ITEM_H - POPUP_PAD, px + 1, py, Theme.BORDER);
		graphics.fill(px + POPUP_W - 1, py - POPUP_PAD - ITEM_H - POPUP_PAD,
				px + POPUP_W, py, Theme.BORDER);
		boolean hover = over(mouseX, mouseY);
		Theme.panel(graphics, boxX, boxY, boxW, boxH, hover ? Theme.BTN_HOVER : Theme.BTN,
				hover ? Theme.ACCENT : Theme.BORDER);
		if (hover) {
			graphics.fill(boxX + 1, boxY + 1, boxX + boxW - 1, boxY + boxH - 1,
					Theme.alpha(Theme.ACCENT, 0.14f));
		}
		String label = Text.fit(font, Text.tr("discbox.party.chat.invite"), boxW - 6);
		graphics.text(font, label, boxX + (boxW - font.width(label)) / 2,
				boxY + (boxH - 8) / 2, Theme.TEXT, false);
	}

	/** Клик по нашему пункту: начинаем раздачу и отправляем код в переписку. */
	public static boolean click(Object screen, double mouseX, double mouseY) {
		if (!ready() || !open(screen) || !over(mouseX, mouseY)) {
			return false;
		}
		String peer = peer();
		if (peer.isEmpty()) {
			return true;
		}
		if (!Party.hosting()) {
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
	 * Тик клиента: подключаемся по чужому приглашению, только пока открыт их
	 * чат, код свежий и мы ещё ни в чьём сеансе. Сеть и смена состояния живут
	 * здесь, а не в кадре отрисовки.
	 */
	public static void tick() {
		if (Party.role() != Party.Role.NONE || !ready()) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		Object screen = minecraft.gui.screen();
		if (!menuScreen.isInstance(screen) || !chatOpen()) {
			return;
		}
		String peer = peer();
		if (peer.isEmpty()) {
			return;
		}
		try {
			List<?> list = (List<?>) messages.invoke(null, peer);
			if (list == null) {
				return;
			}
			for (int i = list.size() - 1; i >= 0 && i >= list.size() - SCAN; i--) {
				String code = invite(list.get(i));
				if (code == null || code.equals(handledCode)) {
					continue;
				}
				handledCode = code;
				Party.connect(code);
				LOGGER.info("discbox: подключение по приглашению из чата, код {}", code);
				return;
			}
		} catch (ReflectiveOperationException | RuntimeException error) {
			warn(error);
		}
	}

	/** Свежий код из чужого сообщения; null — приглашения в нём нет. */
	private static String invite(Object message) {
		try {
			accessors(message.getClass());
			if (Boolean.TRUE.equals(mineOf.invoke(message))
					|| System.currentTimeMillis() - ((Number) sentOf.invoke(message)).longValue()
							> INVITE_TTL_MS) {
				return null;
			}
			Matcher matcher = INVITE.matcher(String.valueOf(textOf.invoke(message)));
			return matcher.find() ? matcher.group(1) : null;
		} catch (ReflectiveOperationException | RuntimeException error) {
			return null;
		}
	}

	/** Аксессоры записи ищутся один раз: в тике их зовут на каждое сообщение. */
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

	/** Открыт ли именно их раздел переписки: в других вкладках не подключаемся. */
	private static boolean chatOpen() {
		try {
			return CHAT_TAB.equals(modTab.get(null));
		} catch (IllegalAccessException | RuntimeException error) {
			return false;
		}
	}

	private static boolean open(Object screen) {
		try {
			return attach.getBoolean(screen);
		} catch (IllegalAccessException | RuntimeException error) {
			return false;
		}
	}

	private static boolean over(double mouseX, double mouseY) {
		return mouseX >= boxX && mouseX < boxX + boxW && mouseY >= boxY && mouseY < boxY + boxH;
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

	/** Все их методы и поля ищем разом: без IntegrationMod приглашений нет. */
	private static boolean ready() {
		if (loaded) {
			return true;
		}
		if (failed) {
			return false;
		}
		try {
			ClassLoader loader = IntegrationChat.class.getClassLoader();
			Class<?> store = Class.forName("com.fennecdevteam.integrationmod.ChatStore", false, loader);
			sendText = store.getDeclaredMethod("sendText", String.class, String.class);
			sendText.setAccessible(true);
			messages = store.getDeclaredMethod("messages", String.class);
			messages.setAccessible(true);
			Class<?> menu = Class.forName("com.fennecdevteam.integrationmod.ModMenu", false, loader);
			modPeer = menu.getDeclaredField("peer");
			modPeer.setAccessible(true);
			modTab = menu.getDeclaredField("tab");
			modTab.setAccessible(true);
			menuScreen = Class.forName("com.fennecdevteam.integrationmod.ModMenu$MenuScreen", false, loader);
			attach = menuScreen.getDeclaredField("attach");
			attach.setAccessible(true);
			loaded = true;
			return true;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
			failed = true;
			warn(error);
			return false;
		}
	}

	private static void warn(Throwable error) {
		if (!warned) {
			warned = true;
			LOGGER.info("discbox: чат IntegrationMod без приглашения — {}",
					error.getClass().getSimpleName());
		}
	}
}
