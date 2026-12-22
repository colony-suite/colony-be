package com.colony.be.identity;

import com.colony.be.account.AccountService;
import com.colony.be.account.UserResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Login, refresh and logout. Tokens travel only in HttpOnly cookies, never in a response body. */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
class AuthController {

	private final AccountService accounts;
	private final TokenService tokens;
	private final LoginRateLimiter limiter;
	private final AuthProperties props;

	@Operation(summary = "Log in with email and password; sets the access and refresh cookies")
	@ApiResponse(responseCode = "200", description = "Logged in; body is the user")
	@ApiResponse(responseCode = "400", description = "Validation errors per field")
	@ApiResponse(responseCode = "401", description = "Wrong email or password (same answer for both)")
	@ApiResponse(responseCode = "429", description = "Too many failed attempts; try again later")
	@PostMapping("/login")
	ResponseEntity<?> login(@Valid @RequestBody LoginRequest r, HttpServletRequest req) {
		var key = AccountService.normalize(r.email()) + "|" + req.getRemoteAddr();
		if (limiter.isBlocked(key)) {
			return error(HttpStatus.TOO_MANY_REQUESTS, SecurityConstants.ERROR_TOO_MANY_ATTEMPTS);
		}
		var user = accounts.authenticate(r.email(), r.password());
		if (user.isEmpty()) {
			limiter.recordFailure(key);
			return error(HttpStatus.UNAUTHORIZED, SecurityConstants.ERROR_INVALID_CREDENTIALS);
		}
		limiter.reset(key);
		UserResponse u = user.get();
		var refresh = tokens.issueRefreshToken(u.id(), r.keep());
		return ResponseEntity.ok().headers(sessionCookies(u.id(), refresh, r.keep())).body(u);
	}

	@Operation(summary = "Swap the refresh cookie for a new access and refresh cookie")
	@ApiResponse(responseCode = "204", description = "Cookies rotated")
	@ApiResponse(responseCode = "401", description = "Missing, expired, revoked or reused refresh token; cookies cleared")
	@PostMapping("/refresh")
	ResponseEntity<?> refresh(@CookieValue(name = SecurityConstants.REFRESH_COOKIE, required = false) String raw) {
		var rotated = raw == null ? java.util.Optional.<TokenService.Rotated>empty() : tokens.rotate(raw);
		if (rotated.isEmpty()) {
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).headers(clearedCookies())
					.body(Map.of("error", SecurityConstants.ERROR_UNAUTHORIZED));
		}
		var r = rotated.get();
		return ResponseEntity.noContent().headers(sessionCookies(r.userId(), r.refreshToken(), r.keepLoggedIn())).build();
	}

	@Operation(summary = "Log out: revoke the refresh token and clear both cookies")
	@ApiResponse(responseCode = "204", description = "Logged out")
	@PostMapping("/logout")
	ResponseEntity<Void> logout(@CookieValue(name = SecurityConstants.REFRESH_COOKIE, required = false) String raw) {
		if (raw != null) {
			tokens.revoke(raw);
		}
		return ResponseEntity.noContent().headers(clearedCookies()).build();
	}

	private static ResponseEntity<Map<String, String>> error(HttpStatus status, String code) {
		return ResponseEntity.status(status).body(Map.of("error", code));
	}

	private HttpHeaders sessionCookies(UUID userId, String refreshToken, boolean keepLoggedIn) {
		var headers = new HttpHeaders();
		headers.add(HttpHeaders.SET_COOKIE, cookie(SecurityConstants.ACCESS_COOKIE, tokens.accessToken(userId), "/", props.accessTtl()));
		// without "keep me logged in" the refresh cookie dies with the browser session (server still caps it at refreshTtl)
		headers.add(HttpHeaders.SET_COOKIE, cookie(SecurityConstants.REFRESH_COOKIE, refreshToken, SecurityConstants.REFRESH_COOKIE_PATH,
				keepLoggedIn ? props.refreshTtlKeepLoggedIn() : null));
		return headers;
	}

	private HttpHeaders clearedCookies() {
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
