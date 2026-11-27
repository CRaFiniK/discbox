package dev.danik.discbox.client;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.party.Party;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicTrack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Экран совместной прослушки: хост показывает код приглашения, гость вписывает
 * его и слушает чужие треки. Сервер у всех один, поэтому адреса на экране нет.
 *
 * <p>Состояние берётся из {@link Party}, поэтому экран всегда показывает то, что
 * происходит на самом деле: приём открыт, подключение идёт, связь потеряна.</p>
 */
public final class PartyScreen extends Screen {
	private static final int PANEL_W = 340;
	private static final int PANEL_H = 208;
	/** Панель хоста выше: под приглашением ещё список заявок гостей. */
	private static final int HOST_PANEL_H = 276;
	private static final int REQUEST_H = 20;
	/** Больше четырёх заявок на панель не влезает; остальные ждут следующего раза. */
	private static final int MAX_REQUESTS = 4;
	private static final int PAD = 10;
	private static final int ROW_H = 20;
	private static final int FIELD_H = 18;

	private int panelX;
	private int panelY;
	private int panelW;
	private int panelH;
	private int contentX;
	private int contentW;

	private EditBox codeField;
	/** Адрес релея: публичный по умолчанию, но его видно и можно сменить. */
	private EditBox relayField;
	/** «Скопировано» живёт до пересборки экрана, а не в статическом Party. */
	private String note = "";

	public PartyScreen() {
		super(Component.translatable("discbox.party.title"));
	}

	@Override
	protected void init() {
		// панель первой: иначе её фон перекроет поля ввода
		addRenderableOnly(this::paint);

		panelW = Math.min(PANEL_W, width - 8);
		panelH = Math.min(Party.hosting() ? HOST_PANEL_H : PANEL_H, height - 8);
		panelX = Math.max(4, (width - panelW) / 2);
		panelY = Math.max(4, (height - panelH) / 2);
		contentX = panelX + PAD;
		contentW = panelW - PAD * 2;

		int bottom = panelY + panelH;
		int doneW = 70;
		addRenderableWidget(IconButton.of(panelX + panelW - PAD - doneW, bottom - PAD - FIELD_H, doneW, FIELD_H,
				IconButton.Glyph.NONE, Component.translatable("discbox.button.done"), IconButton.Tone.SECONDARY,
				button -> onClose()));

		if (Party.hosting()) {
			// ширины — по подписям: «Остановить приглашение» в 140 px уже не помещалось
			int copyW = Math.max(70, font.width(Text.tr("discbox.button.copy")) + 20);
			int stopW = Math.min(contentW - 6 - copyW,
					Math.max(90, font.width(Text.tr("discbox.button.stopHost")) + 20));
			addRenderableWidget(IconButton.of(contentX, bottom - 68, stopW, ROW_H,
					IconButton.Glyph.NONE, Component.translatable("discbox.button.stopHost"),
					IconButton.Tone.SECONDARY, button -> {
						Party.stop();
						refresh();
					}));
			addRenderableWidget(IconButton.of(contentX + stopW + 6, bottom - 68, copyW, ROW_H,
					IconButton.Glyph.NONE, Component.translatable("discbox.button.copy"),
					IconButton.Tone.SECONDARY, button -> copyInvite()));
			addRequestRows();
			return;
		}
		if (Party.guest()) {
			addRenderableWidget(IconButton.of(contentX, bottom - 74, 108, ROW_H,
					IconButton.Glyph.NONE, Component.translatable("discbox.button.leave"),
					IconButton.Tone.SECONDARY, button -> {
						Party.stop();
						refresh();
					}));
			return;
		}

		// никого нет: сверху «Пригласить», ниже — адрес и код друга
		addRenderableWidget(IconButton.of(contentX, panelY + 42, 108, ROW_H,
				IconButton.Glyph.NONE, Component.translatable("discbox.button.invite"),
				IconButton.Tone.SECONDARY, button -> {
					Party.startHosting();
					refresh();
				}));

		int fieldY = panelY + 82;
		int joinW = 96;
		int codeW = contentW - 6 - joinW;

		DiscboxConfig config = DiscboxConfig.get();
		codeField = new EditBox(font, contentX, fieldY, codeW, FIELD_H,
				Component.translatable("discbox.party.field.code"));
		codeField.setMaxLength(Party.CODE_LEN);
		codeField.setHint(Component.translatable("discbox.party.field.code"));
		codeField.setValue(config.partyCode == null ? "" : config.partyCode);
		addRenderableWidget(codeField);

		addRenderableWidget(IconButton.of(contentX + codeW + 6, fieldY, joinW, FIELD_H,
				IconButton.Glyph.NONE, Component.translatable("discbox.button.join"),
				IconButton.Tone.SECONDARY, button -> join()));

		// адрес релея виден и меняется здесь: правка конфига руками не нужна
		int relayY = panelY + 114;
		relayField = new EditBox(font, contentX, relayY, codeW, FIELD_H,
				Component.translatable("discbox.party.relay"));
		relayField.setMaxLength(200);
		relayField.setHint(Component.literal(DiscboxConfig.DEFAULT_RELAY));
		relayField.setValue(config.relayUrl == null ? "" : config.relayUrl);
		addRenderableWidget(relayField);
		addRenderableWidget(IconButton.of(contentX + codeW + 6, relayY, joinW, FIELD_H,
				IconButton.Glyph.NONE, Component.translatable("discbox.button.saveRelay"),
				IconButton.Tone.SECONDARY, button -> saveRelay()));
	}

	/**
	 * Заявки гостей: у каждой «В очередь» и «×». Принятая заявка только встаёт в
	 * очередь и не перебивает то, что играет сейчас.
	 */
	private void addRequestRows() {
		List<Party.Request> requests = Party.requests();
		int takeW = requestTakeWidth();
		for (int i = 0; i < Math.min(requests.size(), MAX_REQUESTS); i++) {
			Party.Request request = requests.get(i);
			int y = requestRowY(i);
			addRenderableWidget(IconButton.of(contentX + contentW - 18 - takeW, y, takeW, ROW_H - 2,
					IconButton.Glyph.NONE, Component.translatable("discbox.party.request.take"),
					IconButton.Tone.SECONDARY, button -> {
						note = Party.accept(request);
						refresh();
					}));
			addRenderableWidget(IconButton.icon(contentX + contentW - 16, y, 16, ROW_H - 2,
					IconButton.Glyph.CLOSE, IconButton.Tone.SECONDARY,
					Component.translatable("discbox.party.request.hide"), button -> {
						Party.dismiss(request);
						refresh();
					}));
		}
	}

	/** Ширина кнопки «В очередь» одна и та же при раскладке и при отрисовке. */
	private int requestTakeWidth() {
		return Math.max(56, font.width(Text.tr("discbox.party.request.take")) + 14);
	}

	private int requestRowY(int index) {
		return panelY + 112 + index * REQUEST_H;
	}

	/** Роль поменялась — пересобираем виджеты под новое состояние. */
	private void refresh() {
		clearWidgets();
		init();
	}

	/** Код в буфер обмена — его и пересылают другу. */
	private void copyInvite() {
		String invite = Party.code();
		Minecraft.getInstance().keyboardHandler.setClipboard(invite);
		note = Text.tr("discbox.party.copied", invite);
	}

	/** Сохраняет адрес релея: пусто — возвращаемся к публичному. */
	private void saveRelay() {
		DiscboxConfig config = DiscboxConfig.get();
		String value = relayField == null ? "" : relayField.getValue().trim();
		config.relayUrl = value.isEmpty() ? DiscboxConfig.DEFAULT_RELAY : value;
		config.save();
		note = Text.tr("discbox.party.relay.saved", Party.relayHost());
	}

	private void join() {
		String code = codeField == null ? "" : codeField.getValue().trim();
		if (code.isEmpty()) {
			return;
		}
		DiscboxConfig config = DiscboxConfig.get();
		config.partyCode = code;
		config.save();
		Party.connect(code);
		refresh();
	}

	@Override
	public void onClose() {
		Minecraft.getInstance().setScreenAndShow(new DiscboxScreen());
	}

	// ---------------------------------------------------------------- отрисовка

	private void paint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		Theme.panel(graphics, panelX, panelY, panelW, panelH, Theme.BG, Theme.BORDER);
		Theme.divider(graphics, panelX, panelY + 20, panelW);
		graphics.text(font, Text.tr("discbox.party.title"), contentX, panelY + 9, Theme.TITLE, Theme.shadow());
		graphics.text(font, Text.fit(font, Text.tr("discbox.party.hint"), contentW),
				contentX, panelY + 23, Theme.TEXT_FAINT);
		String compat = Party.compatWarning();
		if (!compat.isEmpty()) {
			graphics.text(font, Text.fit(font, compat, contentW), contentX, panelY + 34, Theme.ACCENT);
		}

		if (Party.hosting()) {
			graphics.text(font, Text.tr("discbox.party.hosting"), contentX, panelY + 44, Theme.TEXT, Theme.shadow());
			graphics.text(font, Text.tr("discbox.party.address", Party.address()), contentX, panelY + 58,
					Theme.TEXT_DIM);
			graphics.text(font, Text.tr("discbox.party.code", Party.code()), contentX, panelY + 70, Theme.TEXT_DIM);
			graphics.text(font, Text.tr("discbox.party.listeners", Party.listeners()), contentX, panelY + 82,
					Theme.TEXT_DIM);
			graphics.text(font, Text.tr("discbox.party.requests"), contentX, panelY + 98, Theme.TEXT_DIM);
			List<Party.Request> requests = Party.requests();
			if (requests.isEmpty()) {
				graphics.text(font, Text.tr("discbox.party.request.none"), contentX, requestRowY(0) + 5,
						Theme.TEXT_FAINT);
			}
			int textW = contentW - requestTakeWidth() - 26;
			for (int i = 0; i < Math.min(requests.size(), MAX_REQUESTS); i++) {
				Party.Request request = requests.get(i);
				String line = request.name() + ": " + request.track().displayLine();
				graphics.text(font, Text.fit(font, line, textW), contentX, requestRowY(i) + 5, Theme.TEXT);
			}
		} else if (Party.guest()) {
			graphics.text(font, Text.tr("discbox.party.guest", Party.hostName()), contentX, panelY + 44,
					Theme.TEXT, Theme.shadow());
			MusicTrack track = PlayerController.get().current();
			String line = track == null ? Text.tr("discbox.now.nothing") : track.displayLine();
			graphics.text(font, Text.fit(font, line, contentW), contentX, panelY + 58, Theme.TEXT_DIM);
		} else {
			graphics.text(font, Text.tr("discbox.party.join.title"), contentX, panelY + 68, Theme.TEXT_DIM);
			graphics.text(font, Text.tr("discbox.party.relay.label"), contentX, panelY + 104,
					Theme.TEXT_FAINT);
		}

		String status = note.isEmpty() ? Party.status() : note;
		if (!status.isEmpty()) {
			graphics.text(font, Text.fit(font, status, contentW - 80), contentX, panelY + panelH - 44,
					Theme.TEXT_FAINT);
		}
	}
}
