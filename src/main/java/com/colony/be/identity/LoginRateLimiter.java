package com.colony.be.identity;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Fixed-window limit on failed logins per key (email + client IP).
 * ponytail: in-memory, so it only holds on a single instance; move to Postgres or Redis when we run more than one.
 */
@Component
class LoginRateLimiter {

	private static final int SWEEP_ABOVE = 10_000;

	private record Window(long startMillis, int failures) {
	}

	private final Map<String, Window> windows = new ConcurrentHashMap<>();
	private final int maxFailures;
	private final Duration window;
	private final Clock clock;

	@Autowired
	LoginRateLimiter(AuthProperties props) {
		this(props.loginMaxFailures(), props.loginWindow(), Clock.systemUTC());
	}

	LoginRateLimiter(int maxFailures, Duration window, Clock clock) {
		this.maxFailures = maxFailures;
		this.window = window;
		this.clock = clock;
	}

	boolean isBlocked(String key) {
		var w = windows.get(key);
		return w != null && !expired(w) && w.failures() >= maxFailures;
	}

	void recordFailure(String key) {
		if (windows.size() > SWEEP_ABOVE) {
			windows.values().removeIf(this::expired); // keeps a spray of random emails from growing the map forever
		}
		windows.merge(key, new Window(clock.millis(), 1),
				(old, fresh) -> expired(old) ? fresh : new Window(old.startMillis(), old.failures() + 1));
	}

	void reset(String key) {
		windows.remove(key);
	}

	private boolean expired(Window w) {
		return clock.millis() - w.startMillis() >= window.toMillis();
	}
}
