package com.colony.be.identity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class LoginRateLimiterTest {

	Instant now = Instant.parse("2026-12-20T10:00:00Z");
	Clock clock = new Clock() {
		public ZoneOffset getZone() {
			return ZoneOffset.UTC;
		}

		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}

		public Instant instant() {
			return now;
		}
	};
	LoginRateLimiter limiter = new LoginRateLimiter(3, Duration.ofMinutes(15), clock);

	void fail(int times) {
		for (int i = 0; i < times; i++) {
			limiter.recordFailure("a|ip");
		}
	}

	@Test
	void blocksAfterMaxFailuresPerKey() {
		fail(2);
		assertFalse(limiter.isBlocked("a|ip"));
		fail(1);
		assertTrue(limiter.isBlocked("a|ip"));
		assertFalse(limiter.isBlocked("b|ip"));
	}

	@Test
	void successResetsCount() {
		fail(3);
		limiter.reset("a|ip");
		assertFalse(limiter.isBlocked("a|ip"));
	}

	@Test
	void windowExpiryUnblocksAndRestartsCount() {
		fail(3);
		now = now.plus(Duration.ofMinutes(15));
		assertFalse(limiter.isBlocked("a|ip"));
		fail(1);
		assertFalse(limiter.isBlocked("a|ip"));
	}
}
