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
		String frontendUrl,
		/** How long a change-email link works. */
		Duration emailChangeTtl,
		/** A Google/GitHub-only user can change the email only from a session signed in at most this long ago. */
		Duration emailChangeReauthWindow,
		/** The colony-fe confirm page; the emailed link adds {@code ?token=}. */
		String emailChangeUrl) {
}
