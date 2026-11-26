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

/**
 * Экран совместной прослушки: хост показывает адрес и код, гость вписывает их и
 * слушает чужие треки.
 *
 * <p>Состояние берётся из {@link Party}, поэтому экран всегда показывает то, что
 * происходит на самом деле: приём открыт, подключение идёт, связь потеряна.</p>
 */
public final class PartyScreen extends Screen {
	private static final int PANEL_W = 340;
	private static final int PANEL_H = 176;
	private static final int PAD = 10;
	private static final int ROW_H = 20;
	private static final int FIELD_H = 18;

	private int panelX;
	private int panelY;
	private int panelW;
	private int panelH;
	private int contentX;
	private int contentW;

	private EditBox addressField;
	private EditBox codeField;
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
		panelH = Math.min(PANEL_H, height - 8);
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
			addRenderableWidget(IconButton.of(contentX, bottom - 62, 140, ROW_H,
					IconButton.Glyph.NONE, Component.translatable("discbox.button.stopHost"),
					IconButton.Tone.SECONDARY, button -> {
						Party.stop();
						refresh();
					}));
			addRenderableWidget(IconButton.of(contentX + 146, bottom - 62, 120, ROW_H,
					IconButton.Glyph.NONE, Component.translatable("discbox.button.copy"),
					IconButton.Tone.SECONDARY, button -> copyInvite()));
			return;
		}
		if (Party.guest()) {
			addRenderableWidget(IconButton.of(contentX, bottom - 62, 108, ROW_H,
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
		int codeW = 56;
		int joinW = 96;
		int addressW = contentW - 6 - codeW - 6 - joinW;

		DiscboxConfig config = DiscboxConfig.get();
		addressField = new EditBox(font, contentX, fieldY, addressW, FIELD_H,
				Component.translatable("discbox.party.field.address"));
		addressField.setMaxLength(120);
		addressField.setHint(Component.translatable("discbox.party.field.address"));
		addressField.setValue(config.partyAddress == null ? "" : config.partyAddress);
		addRenderableWidget(addressField);

		codeField = new EditBox(font, contentX + addressW + 6, fieldY, codeW, FIELD_H,
				Component.translatable("discbox.party.field.code"));
		codeField.setMaxLength(8);
		codeField.setHint(Component.translatable("discbox.party.field.code"));
		codeField.setValue(config.partyCode == null ? "" : config.partyCode);
		addRenderableWidget(codeField);

		addRenderableWidget(IconButton.of(contentX + addressW + 6 + codeW + 6, fieldY, joinW, FIELD_H,
				IconButton.Glyph.NONE, Component.translatable("discbox.button.join"),
				IconButton.Tone.SECONDARY, button -> join()));
	}

	/** Роль поменялась — пересобираем виджеты под новое состояние. */
	private void refresh() {
		clearWidgets();
		init();
	}

	/** Адрес и код одной строкой в буфер обмена — их и пересылают другу. */
	private void copyInvite() {
		String invite = Party.address() + "  " + Party.code();
		Minecraft.getInstance().keyboardHandler.setClipboard(invite);
		note = Text.tr("discbox.party.copied", invite);
	}

	private void join() {
		String address = addressField == null ? "" : addressField.getValue().trim();
		String code = codeField == null ? "" : codeField.getValue().trim();
		if (address.isEmpty() || code.isEmpty()) {
			return;
		}
		DiscboxConfig config = DiscboxConfig.get();
		config.partyAddress = address;
		config.partyCode = code;
		config.save();
		Party.connect(address, code);
		refresh();
	}

	@Override
	public void onClose() {
		Minecraft.getInstance().setScreenAndShow(new DiscboxScreen());
	}

	// ---------------------------------------------------------------- отрисовка

	private void paint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		Theme.panel(graphics, panelX, panelY, panelW, panelH, Theme.BG, Theme.BORDER);
		graphics.text(font, Text.tr("discbox.party.title"), contentX, panelY + 9, Theme.ACCENT, true);
		graphics.text(font, Text.fit(font, Text.tr("discbox.party.hint"), contentW),
				contentX, panelY + 23, Theme.TEXT_FAINT);
		String compat = Party.compatWarning();
		if (!compat.isEmpty()) {
			graphics.text(font, Text.fit(font, compat, contentW), contentX, panelY + 34, Theme.ACCENT);
		}

		if (Party.hosting()) {
			graphics.text(font, Text.tr("discbox.party.hosting"), contentX, panelY + 44, Theme.TEXT, true);
			graphics.text(font, Text.tr("discbox.party.address", Party.address()), contentX, panelY + 58,
					Theme.TEXT_DIM);
			graphics.text(font, Text.tr("discbox.party.code", Party.code()), contentX, panelY + 70, Theme.TEXT_DIM);
			graphics.text(font, Text.tr("discbox.party.listeners", Party.listeners()), contentX, panelY + 82,
					Theme.TEXT_DIM);
		} else if (Party.guest()) {
			graphics.text(font, Text.tr("discbox.party.guest", Party.hostName()), contentX, panelY + 44,
					Theme.TEXT, true);
			MusicTrack track = PlayerController.get().current();
			String line = track == null ? Text.tr("discbox.now.nothing") : track.displayLine();
			graphics.text(font, Text.fit(font, line, contentW), contentX, panelY + 58, Theme.TEXT_DIM);
		} else {
			graphics.text(font, Text.tr("discbox.party.join.title"), contentX, panelY + 68, Theme.TEXT_DIM);
		}

		String status = note.isEmpty() ? Party.status() : note;
		if (!status.isEmpty()) {
			graphics.text(font, Text.fit(font, status, contentW - 80), contentX, panelY + panelH - 32,
					Theme.TEXT_FAINT);
		}
	}
}
