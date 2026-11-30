package dev.danik.discbox.client;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Тема IntegrationMod: когда он запущен рядом, плеер берёт палитру у него.
 *
 * <p>Публичного API у мода нет, поэтому читаем его же файл настроек
 * ({@code config/integrationmod-menu.properties}, ключ {@code theme}) и
 * включаем свою палитру с тем же характером: наши цвета сняты с его тем.</p>
 */
final class IntegrationTheme {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	private static final String MOD_ID = "integrationmod";
	private static final String FILE = "integrationmod-menu.properties";
	/** Тему меняют редко: перечитывать файл чаще раза в секунду незачем. */
	private static final long CHECK_MS = 1_000;

	/** Имя уже применённой темы; null — ещё не читали. */
	private static String applied;
	private static long checkedAt;

	private IntegrationTheme() {
	}

	/** При старте: без секунды чужой палитры в уже открытом интерфейсе. */
	static void load() {
		if (!present()) {
			return;
		}
		applied = read();
		if (applied != null) {
			apply(applied);
		}
	}

	/** Тик клиента: подхватывает смену темы в IntegrationMod. */
	static void tick() {
		if (!present()) {
			return;
		}
		long now = System.currentTimeMillis();
		if (now - checkedAt < CHECK_MS) {
			return;
		}
		checkedAt = now;
		String name = read();
		if (name == null || name.equals(applied)) {
			return;
		}
		applied = name;
		apply(name);
	}

	private static boolean present() {
		return FabricLoader.getInstance().isModLoaded(MOD_ID);
	}

	/** Имя темы из файла настроек IntegrationMod; null — файла ещё нет. */
	private static String read() {
		Path path = FabricLoader.getInstance().getConfigDir().resolve(FILE);
		if (!Files.isRegularFile(path)) {
			return null;
		}
		Properties properties = new Properties();
		try (InputStream in = Files.newInputStream(path)) {
			properties.load(in);
		} catch (IOException error) {
			return null;
		}
		String name = properties.getProperty("theme", "").trim();
		return name.isEmpty() ? null : name;
	}

	/** Наши палитры сняты с его тем: снег и туман светлые, остальное тёмное. */
	private static void apply(String name) {
		LOGGER.info("discbox: тема IntegrationMod — {}", name);
		switch (name) {
			case "snow", "mist" -> Theme.preset(true);
			case "gta" -> Theme.gta();
			default -> Theme.preset(false);
		}
	}
}
