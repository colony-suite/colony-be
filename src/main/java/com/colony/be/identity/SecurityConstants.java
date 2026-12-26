package com.colony.be.identity;

import java.util.List;

/** Shared strings for the security baseline: public paths, CORS and error bodies. */
public final class SecurityConstants {

	private SecurityConstants() {
	}

	public static final String[] PUBLIC_PATHS = {
			"/api/auth/signup", "/api/auth/login", "/api/auth/refresh", "/api/auth/logout",
			"/api/auth/forgot-password", "/api/auth/reset-password",
			"/api/account/email/confirm", // the emailed link may be opened in a signed-out browser
			"/api/tools",
			"/api/account/avatar/*", // profile photos, shown by tools with a plain <img>; GET is the only method there
			// Google/GitHub client login only; the provider endpoints under /oauth2/ have their own chain (OidcConfig)
			"/oauth2/authorization/**", "/login/oauth2/**",
			"/actuator/health", "/actuator/health/**",
			"/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html",
			// Boot's error page: if it needed auth, every error forwarded here would be masked as a 401
			"/error"
	};

	public static final String CORS_PATH_PATTERN = "/api/**";
	public static final List<String> CORS_ALLOWED_METHODS = List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
	/** Called by tools (browser or server); bearer or client credentials, never cookies. */
	public static final String[] OIDC_CORS_PATHS = {"/oauth2/token", "/oauth2/jwks", "/userinfo"};
	public static final List<String> OIDC_CORS_ALLOWED_HEADERS = List.of("Authorization", "Content-Type");
	public static final String CSRF_HEADER = "X-XSRF-TOKEN";
	public static final List<String> CORS_ALLOWED_HEADERS = List.of("Content-Type", CSRF_HEADER);

	public static final String ERROR_UNAUTHORIZED = "unauthorized";
	public static final String UNAUTHORIZED_BODY = "{\"error\":\"" + ERROR_UNAUTHORIZED + "\"}";
	public static final String ERROR_FORBIDDEN = "forbidden";
	public static final String FORBIDDEN_BODY = "{\"error\":\"" + ERROR_FORBIDDEN + "\"}";
	public static final String ERROR_INVALID_CREDENTIALS = "invalid_credentials";
	public static final String ERROR_TOO_MANY_ATTEMPTS = "too_many_attempts";
	/** Unknown, expired, used or replaced reset token: one answer for all of them. */
	public static final String ERROR_INVALID_RESET_TOKEN = "invalid_reset_token";
	/** Unknown, expired, used or replaced change-email token. */
	public static final String ERROR_INVALID_TOKEN = "invalid_token";
	public static final String ERROR_SAME_EMAIL = "same_email";
	/** A Google/GitHub-only user's session is too old to change the email: sign in again. */
	public static final String ERROR_REAUTH_REQUIRED = "reauth_required";

	public static final String ACCESS_COOKIE = "access_token";
	public static final String REFRESH_COOKIE = "refresh_token";
	/** The refresh cookie is only sent to the auth endpoints, not on every API call. */
	public static final String REFRESH_COOKIE_PATH = "/api/auth";
	public static final String COOKIE_SAME_SITE = "Lax";
}
