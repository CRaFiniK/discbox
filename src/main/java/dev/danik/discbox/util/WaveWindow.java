package dev.danik.discbox.util;

import dev.danik.discbox.provider.MusicTrack;

import java.util.List;

/**
 * Окно очереди волны: длинная сессия не должна копить треки бесконечно и
 * замедлять поиск дублей. Убираем только треки позади текущего, поэтому
 * индексы впереди и само воспроизведение не меняются.
 */
public final class WaveWindow {
	private WaveWindow() {
	}

	/**
	 * Подрезает очередь, если она больше {@code max}: убираем самый минимум
	 * спереди, но никогда не ближе {@code keepBefore} треков до текущего, чтобы
	 * «предыдущий» ещё работал.
	 *
	 * @return новый индекс текущего трека
	 */
	public static int trim(List<MusicTrack> queue, int index, int max, int keepBefore) {
		if (queue.size() <= max) {
			return index;
		}
		int drop = Math.min(index - keepBefore, queue.size() - max);
		if (drop <= 0) {
			return index;
		}
		queue.subList(0, drop).clear();
		return index - drop;
	}
}
