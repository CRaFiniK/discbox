package dev.danik.yandexmusic.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.danik.yandexmusic.config.MusicConfig;
import dev.danik.yandexmusic.player.PlayerController;
import dev.danik.yandexmusic.provider.MusicProviders;
import dev.danik.yandexmusic.provider.yandex.YandexMusicProvider;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

public final class YandexMusicClient implements ClientModInitializer {
	public static final String MOD_ID = "yandexmusic";

	private KeyMapping openKey;

	@Override
	public void onInitializeClient() {
		MusicConfig config = MusicConfig.get();

		MusicProviders.register(new YandexMusicProvider());
		PlayerController.get().setVolume(config.volume);

		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		openKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key." + MOD_ID + ".open", InputConstants.KEY_M, category));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (openKey.consumeClick()) {
				client.setScreenAndShow(new MusicScreen());
			}
		});
	}
}
