package dev.danik.discbox.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.danik.discbox.config.DiscboxConfig;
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
import net.minecraft.resources.Identifier;

public final class DiscboxClient implements ClientModInitializer {
	public static final String MOD_ID = "discbox";

	private KeyMapping openKey;
	private KeyMapping hudKey;
	private NowPlayingHud nowPlayingHud;

	@Override
	public void onInitializeClient() {
		DiscboxConfig config = DiscboxConfig.get();

		MusicProviders.register(new YandexMusicProvider());
		MusicProviders.register(new VkMusicProvider());
		MusicProviders.register(new LocalFilesProvider());
		Theme.load(config.theme);
		PlayerController player = PlayerController.get();
		player.setVolume(config.volume);
		// очередь и режимы из прошлого запуска: трек виден, но сам не играет
		player.restore(config.queue.stream().map(saved -> saved.toTrack()).toList(),
				config.queueIndex, config.queueWave, config.queuePosition);
		player.setShuffle(config.shuffle);
		player.setRepeat(PlayerController.parseRepeat(config.repeat));

		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		openKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key." + MOD_ID + ".open", InputConstants.KEY_M, category));
		hudKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key." + MOD_ID + ".hud", InputConstants.KEY_H, category));

		nowPlayingHud = new NowPlayingHud();
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "now_playing"), nowPlayingHud);

		// Карточка в меню: там её можно таскать по экрану и управлять музыкой даже без мира.
		ScreenHud.register();

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			nowPlayingHud.tick();
			while (openKey.consumeClick()) {
				client.setScreenAndShow(new DiscboxScreen());
			}
			while (hudKey.consumeClick()) {
				DiscboxConfig settings = DiscboxConfig.get();
				settings.hudHidden = !settings.hudHidden;
				settings.save();
			}
		});
	}
}
