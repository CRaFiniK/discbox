package dev.danik.discbox.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Разбор LRC: таймкоды, сдвиг, теги и мусор. */
class LyricsParseTest {
	@Test
	void readsTimedLines() {
		List<LyricsProvider.Line> lines = LyricsProvider.parse("""
				[00:01.50]первая
				[01:02.25]вторая
				""");
		assertEquals(2, lines.size());
		assertEquals(1.5, lines.get(0).seconds(), 0.001);
		assertEquals("первая", lines.get(0).text());
		assertEquals(62.25, lines.get(1).seconds(), 0.001);
	}

	@Test
	void repeatsLineForEveryTimestamp() {
		List<LyricsProvider.Line> lines = LyricsProvider.parse("[00:10.00][01:20.00]припев");
		assertEquals(2, lines.size());
		assertEquals(10, lines.get(0).seconds(), 0.001);
		assertEquals(80, lines.get(1).seconds(), 0.001);
		assertEquals("припев", lines.get(1).text());
	}

	@Test
	void appliesOffsetTag() {
		List<LyricsProvider.Line> lines = LyricsProvider.parse("[offset:-500]\n[00:10.00]строка");
		assertEquals(1, lines.size());
		assertEquals(9.5, lines.get(0).seconds(), 0.001);
	}

	@Test
	void shiftsWholeFileAndClampsToZero() {
		List<LyricsProvider.Line> lines = LyricsProvider.parse("[offset:+250]\n[00:00.10]начало");
		assertEquals(1, lines.size());
		assertEquals(0.35, lines.get(0).seconds(), 0.001);
		assertTrue(lines.get(0).seconds() >= 0);
	}

	@Test
	void skipsMetadataAndEmptyLines() {
		String lrc = """
				[ar:Исполнитель]
				[ti:Название]
				[length:03:20]
				[00:05.00]
				[00:06.00]есть текст
				""";
		List<LyricsProvider.Line> lines = LyricsProvider.parse(lrc);
		assertEquals(1, lines.size());
		assertEquals("есть текст", lines.get(0).text());
	}

	@Test
	void sortsAndDropsDuplicates() {
		String lrc = """
				[00:20.00]вторая
				[00:10.00]первая
				[00:10.000]первая
				""";
		List<LyricsProvider.Line> lines = LyricsProvider.parse(lrc);
		assertEquals(2, lines.size());
		assertEquals("первая", lines.get(0).text());
		assertEquals("вторая", lines.get(1).text());
	}

	@Test
	void acceptsCommaAsDecimalSeparator() {
		List<LyricsProvider.Line> lines = LyricsProvider.parse("[00:12,75]строка");
		assertEquals(1, lines.size());
		assertEquals(12.75, lines.get(0).seconds(), 0.001);
	}

	@Test
	void ignoresBrokenInput() {
		assertTrue(LyricsProvider.parse("").isEmpty());
		assertTrue(LyricsProvider.parse(null).isEmpty());
		assertTrue(LyricsProvider.parse("просто текст без таймкодов").isEmpty());
		assertTrue(LyricsProvider.parse("[без времени]строка").isEmpty());
	}
}
