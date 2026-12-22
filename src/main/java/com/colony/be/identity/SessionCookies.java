package com.colony.be.identity;

import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/** The access and refresh cookies: always HttpOnly, never in a response body. */
@Component
@RequiredArgsConstructor
class SessionCookies {

	static final int USER_AGENT_MAX_LENGTH = 512;

	private final TokenService tokens;
	private final AuthProperties props;

	static String userAgent(String header) {
		return header == null ? null : header.substring(0, Math.min(header.length(), USER_AGENT_MAX_LENGTH));
	}

	HttpHeaders issue(UUID userId, UUID familyId, String refreshToken, boolean keepLoggedIn) {
		var headers = new HttpHeaders();
		headers.add(HttpHeaders.SET_COOKIE, cookie(SecurityConstants.ACCESS_COOKIE, tokens.accessToken(userId, familyId), "/", props.accessTtl()));
		// without "keep me logged in" the refresh cookie dies with the browser session (server still caps it at refreshTtl)
		headers.add(HttpHeaders.SET_COOKIE, cookie(SecurityConstants.REFRESH_COOKIE, refreshToken, SecurityConstants.REFRESH_COOKIE_PATH,
				keepLoggedIn ? props.refreshTtlKeepLoggedIn() : null));
		return headers;
	}

	HttpHeaders cleared() {
		var headers = new HttpHeaders();
		headers.add(HttpHeaders.SET_COOKIE, cookie(SecurityConstants.ACCESS_COOKIE, "", "/", Duration.ZERO));
		headers.add(HttpHeaders.SET_COOKIE, cookie(SecurityConstants.REFRESH_COOKIE, "", SecurityConstants.REFRESH_COOKIE_PATH, Duration.ZERO));
		return headers;
	}

	private String cookie(String name, String value, String path, Duration maxAge) {
		var cookie = ResponseCookie.from(name, value).httpOnly(true).secure(props.cookieSecure())
				.sameSite(SecurityConstants.COOKIE_SAME_SITE).path(path);
		if (maxAge != null) {
			cookie.maxAge(maxAge);
		}
		return cookie.build().toString();
	}
}
