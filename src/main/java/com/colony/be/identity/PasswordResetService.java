package com.colony.be.identity;

import com.colony.be.account.AccountService;
import com.colony.be.identity.internal.PasswordResetToken;
import com.colony.be.identity.internal.PasswordResetTokenRepository;
import com.colony.be.shared.mail.MailService;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Forgot password: email a single-use link, then set the new password and sign out every session. */
@Slf4j
@Service
@RequiredArgsConstructor
class PasswordResetService {

	static final String RESET_SUBJECT = "Reset your Colony password";
	static final String CHANGED_SUBJECT = "Your Colony password was changed";

	private final PasswordResetTokenRepository resets;
	private final AccountService accounts;
	private final TokenService tokens;
	private final MailService mail;
	private final AuthProperties props;

	/** Emails a reset link if the account exists; does nothing otherwise, so callers can't tell the difference. */
	@Transactional
	void request(String email) {
		accounts.findByEmail(email).ifPresentOrElse(user -> {
			log.info("Password reset link sent to user {}", user.id());
			resets.invalidateUnused(user.id());
			var raw = TokenService.randomToken();
			resets.save(new PasswordResetToken(user.id(), TokenService.hash(raw), Instant.now().plus(props.passwordResetTtl())));
			mail.send(user.email(), RESET_SUBJECT, """
					Someone asked to reset the password for your Colony account.

					Set a new password here (the link works once and expires in %d minutes):
					%s?token=%s

					If it wasn't you, ignore this email: your password stays the same.
					""".formatted(props.passwordResetTtl().toMinutes(), props.passwordResetUrl(), raw));
		}, () -> log.info("Password reset requested for an unknown email: nothing sent"));
	}

	/**
	 * Consumes the token, stores the new password and revokes every session.
	 * ponytail: access cookies stay valid until they expire (accessTtl, 15 min), like after logout; tool (OIDC)
	 * authorizations are not revoked.
	 */
	@Transactional
	void reset(String raw, String newPassword) {
		var token = resets.findByTokenHash(TokenService.hash(raw))
				.filter(t -> t.getUsedAt() == null && t.getExpiresAt().isAfter(Instant.now()))
				.orElseThrow(() -> {
					log.info("Password reset refused: unknown, expired or used token");
					return new InvalidResetTokenException();
				});
		if (resets.markUsed(token.getId()) == 0) {
			log.info("Password reset refused: token {} was used concurrently", token.getId());
			throw new InvalidResetTokenException();
		}
		log.info("Password reset for user {}: all sessions revoked", token.getUserId());
		accounts.resetPassword(token.getUserId(), newPassword);
		tokens.revokeOtherSessions(token.getUserId(), null); // null keeps none: every session is signed out
		mail.send(accounts.get(token.getUserId()).email(), CHANGED_SUBJECT, """
				The password for your Colony account was just changed, and every device was signed out.

				If it wasn't you, reset your password again right away.
				""");
	}

	/** Unknown, expired, used or replaced token. */
	static class InvalidResetTokenException extends RuntimeException {
	}
}
