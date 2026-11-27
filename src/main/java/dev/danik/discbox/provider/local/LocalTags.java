package dev.danik.discbox.provider.local;

import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * Теги и длительность MP3 без внешних библиотек: ID3v2.3/2.4 (название,
 * исполнитель, длина, встроенная обложка), затем ID3v1 как запасной вариант.
 *
 * <p>Если тегов нет, длительность оценивается по первому MPEG-фрейму и размеру
 * файла — для CBR это точный расчёт, для VBR приблизительный, но достаточный,
 * чтобы полоса прогресса и перемотка работали.</p>
 */
final class LocalTags {
	/** Сколько байт тега читаем максимум: обложки бывают крупными. */
	private static final int MAX_TAG_BYTES = 8 * 1024 * 1024;
	/** Сколько байт читаем при поиске первого фрейма. */
	private static final int MAX_PROBE_BYTES = 256 * 1024;
	/** Теги на русском почти всегда в этой кодировке, хотя ID3 объявляет latin-1. */
	private static final Charset WINDOWS_1251 = Charset.forName("windows-1251");

	record Tags(String title, String artist, long durationMs, byte[] cover) {
	}

	private LocalTags() {
	}

	static Tags read(Path file) throws IOException {
		Fields fields = new Fields();
		try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
			readId3v2(raf, fields);
			if (fields.title.isEmpty() || fields.artist.isEmpty()) {
				readId3v1(raf, fields);
			}
			if (fields.durationMs <= 0) {
				fields.durationMs = estimateDuration(raf);
			}
		}
		return new Tags(fields.title, fields.artist, fields.durationMs, fields.cover);
	}

	private static final class Fields {
		String title = "";
		String artist = "";
		long durationMs;
		byte[] cover;
	}

	// ---------------------------------------------------------------- ID3v2

	private static void readId3v2(RandomAccessFile raf, Fields fields) {
		byte[] head = new byte[10];
		try {
			raf.seek(0);
			raf.readFully(head);
		} catch (IOException error) {
			return;
		}
		if (head[0] != 'I' || head[1] != 'D' || head[2] != '3') {
			return;
		}
		int major = head[3] & 0xFF;
		if (major != 3 && major != 4) {
			return; // ID3v2.2 со короткими id не поддерживаем — останутся ID3v1 и имя файла
		}
		int size = syncsafe(head, 6);
		if (size <= 0) {
			return;
		}
		byte[] body;
		try {
			body = new byte[Math.min(size, MAX_TAG_BYTES)];
			raf.readFully(body);
		} catch (EOFException truncated) {
			return;
		} catch (IOException error) {
			return;
		}

		int pos = 0;
		while (pos + 10 <= body.length) {
			String id = new String(body, pos, 4, StandardCharsets.ISO_8859_1);
			if (id.charAt(0) == 0) {
				break;
			}
			int frameSize = major >= 4 ? syncsafe(body, pos + 4) : int32(body, pos + 4);
			if (frameSize <= 0 || pos + 10 + frameSize > body.length) {
				break;
			}
			int data = pos + 10;
			switch (id) {
				case "TIT2" -> fields.title = text(body, data, frameSize);
				case "TPE1" -> fields.artist = text(body, data, frameSize);
				case "TLEN" -> fields.durationMs = number(text(body, data, frameSize), fields.durationMs);
				case "APIC" -> {
					if (fields.cover == null) {
						fields.cover = picture(body, data, frameSize);
					}
				}
				default -> {
				}
			}
			pos = data + frameSize;
		}
	}

	/** Текст кадра: первый байт — кодировка, дальше сама строка. */
	private static String text(byte[] body, int offset, int length) {
		if (length <= 1) {
			return "";
		}
		int encoding = body[offset] & 0xFF;
		return decode(body, offset + 1, length - 1, encoding);
	}

	/**
	 * Строка кадра: UTF-16 и UTF-8 читаются по объявленной кодировке, а
	 * «ISO-8859-1» — это почти всегда Windows-1251: в latin-1 русское название
	 * выглядело бы как «Ð¢ÐµÐºÑÑ».
	 */
	private static String decode(byte[] body, int offset, int length, int encoding) {
		if (length <= 0) {
			return "";
		}
		String value;
		if (encoding == 1 || encoding == 2) {
			value = new String(body, offset, length, StandardCharsets.UTF_16);
		} else if (encoding == 3) {
			value = new String(body, offset, length, StandardCharsets.UTF_8);
		} else {
			value = legacy(body, offset, length);
		}
		// в UTF-16 после строки остаётся выравнивающий нулевой байт
		return value.replace("\u0000", "").trim();
	}

	/**
	 * Латинская строка ID3: чистый ASCII берём как есть, корректный UTF-8 — как
	 * UTF-8, всё остальное считаем Windows-1251. Так читаются и латинские теги,
	 * и русские, которые писали старые редакторы.
	 */
	private static String legacy(byte[] body, int offset, int length) {
		boolean ascii = true;
		for (int i = offset; i < offset + length; i++) {
			if (body[i] < 0) {
				ascii = false;
				break;
			}
		}
		if (ascii) {
			return new String(body, offset, length, StandardCharsets.US_ASCII);
		}
		CharsetDecoder utf8 = StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT);
		try {
			return utf8.decode(ByteBuffer.wrap(body, offset, length)).toString();
		} catch (CharacterCodingException error) {
			return new String(body, offset, length, WINDOWS_1251);
		}
	}

	/** Картинка кадра APIC: mime, тип, описание, затем байты изображения. */
	private static byte[] picture(byte[] body, int offset, int length) {
		if (length < 4) {
			return null;
		}
		int encoding = body[offset] & 0xFF;
		int pos = offset + 1;
		int end = offset + length;

		int mimeEnd = pos;
		while (mimeEnd < end && body[mimeEnd] != 0) {
			mimeEnd++;
		}
		pos = Math.min(end, mimeEnd + 1);          // mime + нулевой байт
		pos = Math.min(end, pos + 1);              // тип картинки

		// описание заканчивается нулём (в UTF-16 — двумя нулями)
		int step = encoding == 1 || encoding == 2 ? 2 : 1;
		int descriptionEnd = pos;
		while (descriptionEnd + step <= end) {
			boolean terminator = true;
			for (int i = 0; i < step; i++) {
				if (body[descriptionEnd + i] != 0) {
					terminator = false;
					break;
				}
			}
			if (terminator) {
				break;
			}
			descriptionEnd += step;
		}
		int dataStart = Math.min(end, descriptionEnd + step);
		if (dataStart >= end) {
			return null;
		}
		byte[] image = new byte[end - dataStart];
		System.arraycopy(body, dataStart, image, 0, image.length);
		return image.length == 0 ? null : image;
	}

	// ---------------------------------------------------------------- ID3v1

	private static void readId3v1(RandomAccessFile raf, Fields fields) {
		try {
			long size = raf.length();
			if (size < 128) {
				return;
			}
			byte[] tail = new byte[128];
			raf.seek(size - 128);
			raf.readFully(tail);
			if (tail[0] != 'T' || tail[1] != 'A' || tail[2] != 'G') {
				return;
			}
			String title = legacy(tail, 3, 30);
			String artist = legacy(tail, 33, 30);
			if (fields.title.isEmpty()) {
				fields.title = title;
			}
			if (fields.artist.isEmpty()) {
				fields.artist = artist;
			}
		} catch (IOException ignored) {
			// теги не критичны: останутся имя файла и оценка длительности
		}
	}

	// ---------------------------------------------------------------- длительность

	/** Оценка длительности: размер файла делим на битрейт первого фрейма. */
	private static long estimateDuration(RandomAccessFile raf) {
		try {
			long size = raf.length();
			int probe = (int) Math.min(size, MAX_PROBE_BYTES);
			if (probe < 4) {
				return 0;
			}
			byte[] head = new byte[probe];
			raf.seek(0);
			raf.readFully(head);
			for (int i = 0; i + 4 <= head.length; i++) {
				if ((head[i] & 0xFF) != 0xFF || (head[i + 1] & 0xE0) != 0xE0) {
					continue;
				}
				int version = (head[i + 1] >>> 3) & 0x3;
				int layer = (head[i + 1] >>> 1) & 0x3;
				int bitrateIndex = (head[i + 2] >>> 4) & 0xF;
				int rateIndex = (head[i + 2] >>> 2) & 0x3;
				if (version == 1 || layer != 1 || bitrateIndex == 0 || bitrateIndex == 0xF || rateIndex == 3) {
					continue;
				}
				int bitrate = bitrate(version, bitrateIndex);
				if (bitrate <= 0) {
					continue;
				}
				long audioBytes = size - i;
				return Math.round(audioBytes / (bitrate * 125.0) * 1000);
			}
		} catch (IOException ignored) {
			// оставим нулевую длительность: полоса прогресса просто будет пустой
		}
		return 0;
	}

	private static int bitrate(int version, int index) {
		int[] mpeg1 = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
		int[] mpeg2 = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};
		int[] table = version == 3 ? mpeg1 : mpeg2;
		return index < table.length ? table[index] : 0;
	}

	// ---------------------------------------------------------------- байты

	private static int syncsafe(byte[] data, int offset) {
		if (offset + 4 > data.length) {
			return 0;
		}
		return ((data[offset] & 0x7F) << 21) | ((data[offset + 1] & 0x7F) << 14)
				| ((data[offset + 2] & 0x7F) << 7) | (data[offset + 3] & 0x7F);
	}

	private static int int32(byte[] data, int offset) {
		if (offset + 4 > data.length) {
			return 0;
		}
		return ((data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
				| ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
	}

	private static long number(String value, long fallback) {
		try {
			return Long.parseLong(value.trim());
		} catch (RuntimeException ignored) {
			return fallback;
		}
	}
}
