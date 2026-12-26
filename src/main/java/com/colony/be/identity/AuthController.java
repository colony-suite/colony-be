package com.colony.be.identity;

import com.colony.be.account.AccountService;
import com.colony.be.account.UserResponse;
import com.colony.be.shared.logging.MdcTaskDecorator;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Login, refresh, logout and forgot password. Tokens travel only in HttpOnly cookies, never in a response body. */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
class AuthController {

	private final AccountService accounts;
	private final TokenService tokens;
	private final LoginRateLimiter limiter;
	private final SessionCookies cookies;
	private final PasswordResetService resets;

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
		var issued = tokens.issueRefreshToken(u.id(), r.keep(), SessionCookies.userAgent(req.getHeader(HttpHeaders.USER_AGENT)));
		return ResponseEntity.ok().headers(cookies.issue(u.id(), issued.familyId(), issued.refreshToken(), r.keep())).body(u);
	}

	@Operation(summary = "Swap the refresh cookie for a new access and refresh cookie")
	@ApiResponse(responseCode = "204", description = "Cookies rotated")
	@ApiResponse(responseCode = "401", description = "Missing, expired, revoked or reused refresh token; cookies cleared")
	@PostMapping("/refresh")
	ResponseEntity<?> refresh(@CookieValue(name = SecurityConstants.REFRESH_COOKIE, required = false) String raw) {
		var rotated = raw == null ? java.util.Optional.<TokenService.Rotated>empty() : tokens.rotate(raw);
		if (rotated.isEmpty()) {
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).headers(cookies.cleared())
					.body(Map.of("error", SecurityConstants.ERROR_UNAUTHORIZED));
		}
		var r = rotated.get();
		return ResponseEntity.noContent().headers(cookies.issue(r.userId(), r.familyId(), r.refreshToken(), r.keepLoggedIn())).build();
	}

	@Operation(summary = "Log out: revoke the refresh token and clear both cookies")
	@ApiResponse(responseCode = "204", description = "Logged out")
	@PostMapping("/logout")
	ResponseEntity<Void> logout(@CookieValue(name = SecurityConstants.REFRESH_COOKIE, required = false) String raw) {
		if (raw != null) {
			tokens.revoke(raw);
		}
		return ResponseEntity.noContent().headers(cookies.cleared()).build();
	}

	@Operation(summary = "Email a password reset link if the account exists; the answer is the same either way")
	@ApiResponse(responseCode = "202", description = "Accepted (whether or not the email has an account)")
	@ApiResponse(responseCode = "400", description = "Validation errors per field")
	@ApiResponse(responseCode = "403", description = "Missing CSRF token")
	@ApiResponse(responseCode = "429", description = "Too many requests for this email or from this IP; try again later")
	@PostMapping("/forgot-password")
	ResponseEntity<?> forgotPassword(@Valid @RequestBody ForgotPasswordRequest r, HttpServletRequest req) {
		var byEmail = "forgot:" + AccountService.normalize(r.email());
		var byIp = "forgot-ip:" + req.getRemoteAddr();
		if (limiter.isBlocked(byEmail) || limiter.isBlocked(byIp)) {
			return error(HttpStatus.TOO_MANY_REQUESTS, SecurityConstants.ERROR_TOO_MANY_ATTEMPTS);
		}
		limiter.recordFailure(byEmail); // every request counts, not just failures
		limiter.recordFailure(byIp);
		// off the request thread: the lookup, token insert and mail never show up in the response time
		Thread.ofVirtual().start(MdcTaskDecorator.wrap(() -> resets.request(r.email())));
		return ResponseEntity.accepted().build();
	}

	@Operation(summary = "Set a new password with the emailed token; signs out every session")
	@ApiResponse(responseCode = "204", description = "Password changed; every session revoked")
	@ApiResponse(responseCode = "400", description = "Validation errors per field, or invalid_reset_token if the token is unknown, expired or used")
	@ApiResponse(responseCode = "403", description = "Missing CSRF token")
	@PostMapping("/reset-password")
	ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest r) {
		resets.reset(r.token(), r.newPassword());
		return ResponseEntity.noContent().build();
	}

	@ExceptionHandler(PasswordResetService.InvalidResetTokenException.class)
	ResponseEntity<Map<String, String>> invalidResetToken() {
		return error(HttpStatus.BAD_REQUEST, SecurityConstants.ERROR_INVALID_RESET_TOKEN);
	}

	private static ResponseEntity<Map<String, String>> error(HttpStatus status, String code) {
		return ResponseEntity.status(status).body(Map.of("error", code));
	}
}
