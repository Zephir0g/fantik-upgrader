package dev.fantik.account;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Не больше {@code limit} событий на ключ за окно времени: защищает от перебора паролей и от
 * массовой регистрации. Счётчики живут в памяти — после перезапуска сервера начинаются заново.
 */
final class Throttle {

	private record Window(Instant start, int count) {
	}

	private static final int MAX_KEYS = 50_000;

	private final int limit;
	private final Duration window;
	private final Map<String, Window> windows = new ConcurrentHashMap<>();

	Throttle(int limit, Duration window) {
		this.limit = limit;
		this.window = window;
	}

	boolean allowed(String key, Instant now) {
		Window current = windows.get(key);
		return current == null || expired(current, now) || current.count() < limit;
	}

	void hit(String key, Instant now) {
		windows.compute(key, (k, current) -> current == null || expired(current, now)
				? new Window(now, 1)
				: new Window(current.start(), current.count() + 1));
		if (windows.size() > MAX_KEYS) {
			windows.values().removeIf(w -> expired(w, now));
		}
	}

	void reset(String key) {
		windows.remove(key);
	}

	private boolean expired(Window w, Instant now) {
		return !w.start().plus(window).isAfter(now);
	}
}
