package dev.danik.discbox.util;

/**
 * Разбор заголовка MP3-фрейма. Перемотка у JLayer идёт по номерам фреймов,
 * поэтому частоту фреймов надо знать точно: у MPEG-1 фрейм — 1152 сэмпла,
 * у MPEG-2/2.5 — 576, и при 22–24 кГц фреймов вдвое больше, чем при 44.1 кГц.
 */
public final class Mp3 {
	/** MPEG-1 Layer III при 44.1 кГц — 38.28125 фрейма в секунду. */
	public static final double FALLBACK_FRAMES_PER_SECOND = 38.28125;

	private Mp3() {
	}

	/** Фреймов в секунду у этого потока; запасное значение, если заголовок не найден. */
	public static double framesPerSecond(byte[] audio) {
		if (audio == null || audio.length < 5) {
			return FALLBACK_FRAMES_PER_SECOND;
		}
		int limit = Math.min(audio.length - 4, 8192);
		for (int i = 0; i < limit; i++) {
			if ((audio[i] & 0xFF) != 0xFF || (audio[i + 1] & 0xE0) != 0xE0) {
				continue;
			}
			int header = ((audio[i] & 0xFF) << 24) | ((audio[i + 1] & 0xFF) << 16)
					| ((audio[i + 2] & 0xFF) << 8) | (audio[i + 3] & 0xFF);
			int version = (header >>> 19) & 0x3;
			int layer = (header >>> 17) & 0x3;
			int bitrate = (header >>> 12) & 0xF;
			int rateIndex = (header >>> 10) & 0x3;
			if (version == 1 || layer != 1 || bitrate == 0xF || rateIndex == 3) {
				continue;
			}
			int rate = sampleRate(version, rateIndex);
			if (rate <= 0) {
				continue;
			}
			int samplesPerFrame = version == 3 ? 1152 : 576;
			// проверяем, что это настоящий поток, а не случайный «синхро-байт»:
			// следующий фрейм должен начинаться там, где кончается этот
			int length = frameLength(header, version, bitrate, rate);
			int next = i + length;
			if (length > 0 && next + 1 < audio.length && !isSync(audio, next)) {
				continue;
			}
			return rate / (double) samplesPerFrame;
		}
		return FALLBACK_FRAMES_PER_SECOND;
	}

	/** Номер фрейма, с которого начинается указанная секунда (для перемотки). */
	public static int frameForSeconds(byte[] audio, double seconds) {
		double from = Math.max(0, seconds);
		long frame = Math.round(from * framesPerSecond(audio));
		return (int) Math.min(Integer.MAX_VALUE, Math.max(0, frame));
	}

	/** Начинается ли на этой позиции заголовок фрейма. */
	private static boolean isSync(byte[] audio, int offset) {
		return offset + 1 < audio.length
				&& (audio[offset] & 0xFF) == 0xFF
				&& (audio[offset + 1] & 0xE0) == 0xE0;
	}

	/** Длина фрейма в байтах: по ней проверяется, что заголовок не случайный. */
	private static int frameLength(int header, int version, int bitrateIndex, int sampleRate) {
		int[] mpeg1 = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
		int[] mpeg2 = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};
		int[] table = version == 3 ? mpeg1 : mpeg2;
		if (bitrateIndex <= 0 || bitrateIndex >= table.length) {
			return 0;
		}
		int padding = (header >>> 9) & 0x1;
		// MPEG-1: 144 * битрейт / частота, MPEG-2 и 2.5: вдвое короче
		int coefficient = version == 3 ? 144 : 72;
		return coefficient * table[bitrateIndex] * 1000 / sampleRate + padding;
	}

	/** Частота дискретизации из заголовка фрейма (0 — версия/индекс не распознаны). */
	private static int sampleRate(int version, int index) {
		int[][] rates = {{11025, 12000, 8000}, null, {22050, 24000, 16000}, {44100, 48000, 32000}};
		int[] row = rates[version];
		return row == null ? 0 : row[index];
	}
}
