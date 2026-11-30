package dev.danik.discbox.player;

import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicProviders;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.util.Errors;
import net.minecraft.client.resources.language.I18n;
import org.slf4j.Logger;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Догрузка «волны» из сервиса: отдельный класс, чтобы сложная сетевая часть с
 * повторной попыткой и отложенным колбэком не раздувала {@link PlayerController}.
 *
 * <p>Очередь и её состояние по-прежнему принадлежат контроллеру: загрузчик
 * получает ссылку на очередь, читает текущий индекс и текущий трек через
 * лямбды, а статус пишет через сеттер. Блокировки идут по тому же монитору
 * (инстансу контроллера), поэтому гонок с остальными {@code synchronized(this)}
 * нет.</p>
 */
final class WaveLoader {
	private final Object lock;
	private final ExecutorService io;
	private final List<MusicTrack> queue;
	private final IntSupplier index;
	private final Supplier<MusicTrack> currentTrack;
	private final Runnable trim;
	private final Supplier<String> status;
	private final Consumer<String> setStatus;
	private final Logger logger;

	/** Порция уже качается: новые просьбы ждут её завершения. */
	private boolean appending;
	/** Просьба догрузить волну, пришедшая, пока порция уже качается. */
	private IntConsumer pendingAppend;

	WaveLoader(Object lock, ExecutorService io, List<MusicTrack> queue, IntSupplier index,
			Supplier<MusicTrack> currentTrack, Runnable trim, Supplier<String> status,
			Consumer<String> setStatus, Logger logger) {
		this.lock = lock;
		this.io = io;
		this.queue = queue;
		this.index = index;
		this.currentTrack = currentTrack;
		this.trim = trim;
		this.status = status;
		this.setStatus = setStatus;
		this.logger = logger;
	}

	/** Новая очередь: прошлая догрузка больше не ждётся. */
	void reset() {
		appending = false;
	}

	private boolean hasTrack(MusicTrack track) {
		for (MusicTrack queued : queue) {
			if (queued.providerId().equals(track.providerId()) && queued.id().equals(track.id())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Догружает следующую порцию волны и вызывает {@code after} в потоке ввода-вывода.
	 * Без {@code after} работает как предзагрузка.
	 */
	void append(IntConsumer after) {
		MusicTrack last = currentTrack.get();
		if (last == null) {
			if (after != null) {
				after.accept(0);
			}
			return;
		}

		MusicProvider provider = MusicProviders.byId(last.providerId());
		if (provider == null) {
			if (after != null) {
				after.accept(0);
			}
			return;
		}

		List<MusicTrack> snapshot;
		synchronized (lock) {
			if (appending) {
				// порция уже качается: выполним просьбу на ней, а не на пустом ответе
				pendingAppend = after;
				return;
			}
			appending = true;
			// продолжение берём от играющего трека, а не от конца очереди: пара
			// треков впереди ещё не звучала, и сервис продолжал бы с них
			snapshot = List.copyOf(queue.subList(0, Math.min(queue.size(), index.getAsInt() + 1)));
		}

		if (status.get().isEmpty()) {
			setStatus.accept(I18n.get("discbox.status.appending"));
		}

		io.submit(() -> {
			List<MusicTrack> more = List.of();
			String problem = "";
			// одна повторная попытка: короткий обрыв сети не должен обрывать волну
			for (int attempt = 1; attempt <= 2; attempt++) {
				try {
					List<MusicTrack> fetched = provider.moreWave(snapshot).join();
					if (fetched != null) {
						more = fetched;
					}
					problem = "";
					break;
				} catch (Exception error) {
					problem = Errors.text(error);
					logger.warn("discbox: догрузка волны не удалась (попытка {}): {}", attempt, problem);
					if (attempt == 1) {
						sleepQuietly(400);
					}
				}
			}

			IntConsumer deferred;
			int added;
			synchronized (lock) {
				appending = false;
				int before = queue.size();
				for (MusicTrack track : more) {
					if (track != null && !hasTrack(track)) {
						queue.add(track);
					}
				}
				added = queue.size() - before;
				trim.run();
				deferred = pendingAppend;
				pendingAppend = null;
			}
			if (!problem.isEmpty()) {
				// причина видна в статусе, а не только в логе
				setStatus.accept(I18n.get("discbox.status.waveError", problem));
			} else if (status.get().equals(I18n.get("discbox.status.appending"))) {
				setStatus.accept("");
			}
			if (after != null) {
				after.accept(added);
			}
			if (deferred != null) {
				deferred.accept(added);
			}
		});
	}

	/** Ожидание между попытками: прерывание не должно теряться. */
	private static void sleepQuietly(long millis) {
		try {
			Thread.sleep(millis);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}
}
