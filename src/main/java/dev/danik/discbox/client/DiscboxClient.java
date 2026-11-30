package dev.danik.discbox.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.discord.DiscordRpc;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicProviders;
import dev.danik.discbox.provider.local.LocalFilesProvider;
import dev.danik.discbox.provider.vk.VkMusicProvider;
import dev.danik.discbox.provider.yandex.YandexMusicProvider;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.resources.Identifier;

public final class DiscboxClient implements ClientModInitializer {
	public static final String MOD_ID = "discbox";

	private static KeyMapping openKey;
	private static KeyMapping hudKey;
	/** Окно текста песни: включается и выключается отдельно от всего HUD. */
	private static KeyMapping lyricsKey;
	/** Медиа-клавиши: по умолчанию не назначены — игрок вешает их сам в управлении. */
	private static KeyMapping playKey;
	private static KeyMapping nextKey;
	private static KeyMapping previousKey;
	/** Коды медиа-клавиш GLFW: предыдущий трек, следующий трек, пауза. */
	private static final int MEDIA_PREVIOUS = 176;
	private static final int MEDIA_NEXT = 177;
	private static final int MEDIA_PLAY_PAUSE = 179;
	private NowPlayingHud nowPlayingHud;

	/**
	 * Старые версии сохраняли «не назначено» как key.keyboard.-1, а MC 26.3/SDL3
	 * падает в {@code KeyMapping.setAll -> InputConstants.isKeyDown(-1)} при
	 * заходе в мир. Чистим такие привязки сразу после регистрации (options.txt
	 * уже успел их применить).
	 */
	private static void sanitizeUnbound(KeyMapping... mappings) {
		for (KeyMapping mapping : mappings) {
			if (mapping == null || mapping.isUnbound()) {
				continue;
			}
			String saved = mapping.saveString();
			if (saved.startsWith("key.keyboard.")) {
				try {
					int value = Integer.parseInt(saved.substring("key.keyboard.".length()));
					if (value < 0) {
						mapping.setKey(InputConstants.UNKNOWN);
					}
				} catch (NumberFormatException ignored) {
					// не числовой код — ничего не трогаем
				}
			}
		}
	}

	/** Экран, из которого открыли плеер: туда же возвращаемся по Escape. */
	private static Screen returnTo;

	/**
	 * Открывает плеер с любого места: из мира, главного меню, паузы или
	 * инвентаря. Экран запоминается, чтобы закрытие вернуло туда же.
	 */
	static void openPlayer() {
		Minecraft minecraft = Minecraft.getInstance();
		Screen current = minecraft.gui.screen();
		if (current instanceof DiscboxScreen) {
			return;
		}
		// с IntegrationMod управление идёт через его меню: открываемся его вкладкой
		if (IntegrationLook.openMusicTab()) {
			returnTo = null;
			return;
		}
		// не запоминаем экраны мода — иначе Escape ходил бы по кругу
		returnTo = (current instanceof PlaylistScreen || current instanceof ThemeScreen
				|| current instanceof PartyScreen || current instanceof EqualizerScreen) ? null : current;
		minecraft.setScreenAndShow(new DiscboxScreen());
	}

	/** Полное окно плеера: поиск, настройки, провайдеры — открывается из панели. */
	static void openFullPlayer() {
		Minecraft minecraft = Minecraft.getInstance();
		Screen current = minecraft.gui.screen();
		returnTo = current;
		minecraft.setScreenAndShow(new DiscboxScreen());
	}

	/** Закрытие плеера: прежний экран, а если его не было — обратно в игру. */
	static void closePlayer() {
		Screen back = returnTo;
		returnTo = null;
		// тем же способом, каким ванильные экраны возвращают к предыдущему
		Minecraft.getInstance().gui.setScreen(back);
	}

	/** Нажата ли привязка «Плеер музыки» — по текущим настройкам игрока. */
	static boolean isOpenKey(KeyEvent event) {
		return openKey != null && openKey.matches(event);
	}

	/** Нажата ли привязка карточки «сейчас играет». */
	static boolean isHudKey(KeyEvent event) {
		return hudKey != null && hudKey.matches(event);
	}

	/** Нажата ли клавиша окна текста (в мире и на экранах меню). */
	static boolean isLyricsKey(KeyEvent event) {
		return lyricsKey != null && lyricsKey.matches(event);
	}

	/**
	 * Скрывает или показывает карточку. Вынесено из тика, потому что на экранах
	 * меню привязки не опрашиваются: там эту клавишу ловит {@link ScreenHud}.
	 */
	static void toggleHud() {
		DiscboxConfig settings = DiscboxConfig.get();
		settings.hudHidden = !settings.hudHidden;
		settings.save();
	}

	/**
	 * Убирает и возвращает окно текста. Настройка живёт в конфиге, поэтому
	 * выбор сохраняется между запусками; карточку HUD это не трогает.
	 */
	static void toggleLyrics() {
		DiscboxConfig settings = DiscboxConfig.get();
		settings.lyricsWindow = !settings.lyricsWindow;
		settings.save();
		LyricsWindow.refresh();
	}

	@Override
	public void onInitializeClient() {
		DiscboxConfig config = DiscboxConfig.get();

		MusicProviders.register(new YandexMusicProvider());
		MusicProviders.register(new VkMusicProvider());
		MusicProviders.register(new LocalFilesProvider());
		Theme.load(config.theme);
		// рядом IntegrationMod — берём его тему, она задаёт палитру плеера
		IntegrationLook.load();
		PlayerController player = PlayerController.get();
		player.setVolume(config.volume);
		// очередь и режимы из прошлого запуска: трек виден, но сам не играет
		player.restore(config.queue.stream().map(DiscboxConfig.SavedTrack::toTrack).toList(),
				config.queueIndex, config.queueWave, config.queuePosition);
		player.setShuffle(config.shuffle);
		player.setRepeat(PlayerController.parseRepeat(config.repeat));
		player.setEqualizer(config.eqLowDb, config.eqMidDb, config.eqHighDb);

		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		openKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key." + MOD_ID + ".open", InputConstants.KEY_M, category));
		hudKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key." + MOD_ID + ".hud", InputConstants.KEY_H, category));
		lyricsKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key." + MOD_ID + ".lyrics", InputConstants.KEY_L, category));
		// По умолчанию — настоящие медиа-клавиши клавиатуры (GLFW: 176/177/179),
		// поэтому транспорт работает без настройки; переназначить можно в управлении
		playKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key." + MOD_ID + ".playpause", MEDIA_PLAY_PAUSE, category));
		nextKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key." + MOD_ID + ".next", MEDIA_NEXT, category));
		previousKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key." + MOD_ID + ".previous", MEDIA_PREVIOUS, category));
		sanitizeUnbound(playKey, nextKey, previousKey);

		nowPlayingHud = new NowPlayingHud();
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "now_playing"), nowPlayingHud);
		// текст песни — отдельным окном справа от карточки
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "lyrics"),
				(graphics, delta) -> {
					// в мире — текст у хотбара; в плеере его рисует экран, в меню — ScreenHud
					if (!DiscboxScreen.isOpen() && Minecraft.getInstance().gui.screen() == null) {
						LyricsWindow.renderHud(graphics);
					}
				});

		// Карточка в меню: там её можно таскать по экрану и управлять музыкой даже без мира.
		ScreenHud.register();

		// Rich Presence в Discord: включается сам, если в конфиге есть client_id
		DiscordRpc.get().start();

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			nowPlayingHud.tick();
			IntegrationLook.tick();
			IntegrationChat.tick();
			LyricsWindow.tick();
			while (openKey.consumeClick()) {
				openPlayer();
			}
			while (hudKey.consumeClick()) {
				toggleHud();
			}
			while (lyricsKey.consumeClick()) {
				toggleLyrics();
			}
			PlayerController music = PlayerController.get();
			// кроссфейд проверяется по позиции трека, а её знает только плеер
			music.tick();
			while (playKey.consumeClick()) {
				if (music.current() != null) {
					music.togglePause();
				}
			}
			while (nextKey.consumeClick()) {
				music.next();
			}
			while (previousKey.consumeClick()) {
				music.previous();
			}
		});
	}
}
