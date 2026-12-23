package com.colony.be.identity;

import com.colony.be.account.AccountConstants;
import com.colony.be.account.AccountService;
import com.colony.be.account.ChangePasswordRequest;
import com.colony.be.account.DeleteAccountRequest;
import com.colony.be.account.UserResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Account endpoints that touch sessions or cookies, so they live in identity. The current session is the {@code sid}
 * claim of the access cookie (the refresh cookie is scoped to /api/auth and never arrives here).
 */
@RestController
@RequestMapping("/api/account")
@RequiredArgsConstructor
class AccountSessionController {

	private final AccountService accounts;
	private final TokenService tokens;
	private final SessionCookies cookies;
	private final JdbcTemplate jdbc;
	private final HttpServletRequest request; // request-scoped proxy

	record AccountExport(Instant exportedAt, UserResponse user, List<SessionResponse> sessions) {
	}

	@Operation(summary = "Signed-in sessions (one per login), with the one making this request marked current")
	@ApiResponse(responseCode = "200", description = "Active sessions, most recently used first")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@GetMapping("/sessions")
	List<SessionResponse> sessions(Authentication auth) {
		return tokens.sessions(userId(auth), sessionId());
	}

	// ponytail: a revoked session's access cookie works until it expires (accessTtl, 15 min), like after logout
	@Operation(summary = "Sign out one session")
	@ApiResponse(responseCode = "204", description = "Session revoked")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@ApiResponse(responseCode = "403", description = "Missing CSRF token")
	@ApiResponse(responseCode = "404", description = "No such session for this user")
	@DeleteMapping("/sessions/{id}")
	ResponseEntity<?> revoke(@PathVariable UUID id, Authentication auth) {
		if (!tokens.revokeSession(userId(auth), id)) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", AccountConstants.ERROR_NOT_FOUND));
		}
		return ResponseEntity.noContent().build();
	}

	@Operation(summary = "Sign out every session except this one")
	@ApiResponse(responseCode = "204", description = "Other sessions revoked")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@ApiResponse(responseCode = "403", description = "Missing CSRF token")
	@PostMapping("/sessions/revoke-others")
	ResponseEntity<Void> revokeOthers(Authentication auth) {
		tokens.revokeOtherSessions(userId(auth), sessionId());
		return ResponseEntity.noContent().build();
	}

	// ponytail: no rate limit on the password check; the caller already holds a session. Reuse LoginRateLimiter if needed
	@Operation(summary = "Change the password, or set a first one (no currentPassword) when hasPassword is false; signs out every other session")
	@ApiResponse(responseCode = "204", description = "Password changed")
	@ApiResponse(responseCode = "400", description = "Validation errors per field, or invalid_password if the current one is wrong")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@ApiResponse(responseCode = "403", description = "Missing CSRF token")
	@PostMapping("/password")
	@Transactional
	ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordRequest r, Authentication auth) {
		accounts.changePassword(userId(auth), r.currentPassword(), r.newPassword());
		tokens.revokeOtherSessions(userId(auth), sessionId());
		return ResponseEntity.noContent().build();
	}

	@Operation(summary = "Download the account's data as JSON (profile and sessions)")
	@ApiResponse(responseCode = "200", description = "JSON file download")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@GetMapping("/export")
	ResponseEntity<AccountExport> export(Authentication auth) {
		var body = new AccountExport(Instant.now(), accounts.get(userId(auth)), tokens.sessions(userId(auth), sessionId()));
		return ResponseEntity.ok()
				.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("colony-account.json").build().toString())
				.body(body);
	}

	@Operation(summary = "Delete the account, confirmed by the password or, when hasPassword is false, the account email: removes the user and every session and tool authorization, clears the cookies")
	@ApiResponse(responseCode = "204", description = "Deleted; cookies cleared")
	@ApiResponse(responseCode = "400", description = "Validation errors per field, or invalid_password if the password (or, with no password, the email) is wrong")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@ApiResponse(responseCode = "403", description = "Missing CSRF token")
	@DeleteMapping
	@Transactional
	ResponseEntity<Void> delete(@RequestBody DeleteAccountRequest r, Authentication auth) {
		var user = userId(auth);
		accounts.delete(user, r.password(), r.email()); // refresh tokens go with the user row (ON DELETE CASCADE)
		// the authorization server's tables key on principal_name with no FK, so nothing cascades there
		jdbc.update("DELETE FROM oauth2_authorization WHERE principal_name = ?", user.toString());
		jdbc.update("DELETE FROM oauth2_authorization_consent WHERE principal_name = ?", user.toString());
		return ResponseEntity.noContent().headers(cookies.cleared()).build();
	}

	@ExceptionHandler(AccountService.InvalidPasswordException.class)
	ResponseEntity<Map<String, String>> invalidPassword() {
		// 400, not 401: a 401 would make the frontend treat the session as expired
		return ResponseEntity.badRequest().body(Map.of("error", AccountConstants.ERROR_INVALID_PASSWORD));
	}

	private static UUID userId(Authentication auth) {
		return UUID.fromString(auth.getName());
	}

	private UUID sessionId() {
		return request.getAttribute(SecurityConfig.AccessTokenFilter.SESSION_ATTRIBUTE) instanceof UUID sid ? sid : null;
	}
}
