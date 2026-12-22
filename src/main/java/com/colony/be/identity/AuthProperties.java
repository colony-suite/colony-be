package com.colony.be.identity;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code colony.auth.*}; defaults live in application.yml. */
@ConfigurationProperties("colony.auth")
record AuthProperties(
		String jwtSecret,
		Duration accessTtl,
		Duration refreshTtl,
		Duration refreshTtlKeepLoggedIn,
		boolean cookieSecure,
		int loginMaxFailures,
		Duration loginWindow,
		Duration passwordResetTtl,
		/** The colony-fe reset page; the emailed link adds {@code ?token=}. */
		String passwordResetUrl,
		/** colony-fe: Google/GitHub sign-in lands here, and failures go to its /login with ?error=. */
		String frontendUrl) {
}
