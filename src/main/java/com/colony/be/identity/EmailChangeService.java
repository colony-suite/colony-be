package com.colony.be.identity;

import com.colony.be.account.AccountService;
import com.colony.be.identity.internal.EmailChangeToken;
import com.colony.be.identity.internal.EmailChangeTokenRepository;
import com.colony.be.shared.mail.MailService;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Change email: the user proves it is them, a link goes to the new address, and opening it swaps the email. */
@Slf4j
@Service
@RequiredArgsConstructor
class EmailChangeService {

	static final String CONFIRM_SUBJECT = "Confirm your new Colony email";
	static final String CHANGED_SUBJECT = "Your Colony email was changed";

	private final EmailChangeTokenRepository changes;
	private final AccountService accounts;
	private final TokenService tokens;
	private final MailService mail;
	private final AuthProperties props;

	/**
	 * Checks the password (or, with none, that the session signed in recently) and mails a confirmation link to the
	 * new address. Replaces the user's earlier links.
	 *
	 * @param sessionId the request's {@code sid}; null counts as an old session
	 * @throws SameEmailException it is already the account email
	 * @throws AccountService.InvalidPasswordException wrong password
	 * @throws ReauthRequiredException a Google/GitHub-only user whose session is too old
	 * @throws AccountService.DuplicateEmailException another account has it (confirm checks again)
	 */
	@Transactional
	void request(UUID userId, UUID sessionId, String newEmail, String password) {
		var user = accounts.get(userId);
		var email = AccountService.normalize(newEmail);
		if (email.equals(user.email())) {
			log.info("Email change refused for user {}: same email", userId);
			throw new SameEmailException();
		}
		if (user.hasPassword()) {
			accounts.checkPassword(userId, password);
		} else if (!recentlySignedIn(userId, sessionId)) {
			log.info("Email change refused for user {}: session too old, re-auth required", userId);
			throw new ReauthRequiredException();
		}
		if (accounts.findByEmail(email).isPresent()) {
			log.info("Email change refused for user {}: address taken", userId);
			throw new AccountService.DuplicateEmailException();
		}
		log.info("Email change link sent for user {}", userId);
		changes.invalidateUnused(userId);
		var raw = TokenService.randomToken();
		changes.save(new EmailChangeToken(userId, email, TokenService.hash(raw), Instant.now().plus(props.emailChangeTtl())));
		mail.send(email, CONFIRM_SUBJECT, """
				Someone asked to change the email of a Colony account to this address.

				Confirm it here (the link works once and expires in %d hours):
				%s?token=%s

				If it wasn't you, ignore this email: nothing changes.
				""".formatted(props.emailChangeTtl().toHours(), props.emailChangeUrl(), raw));
	}

	private boolean recentlySignedIn(UUID userId, UUID sessionId) {
		return sessionId != null && tokens.sessionCreatedAt(userId, sessionId)
				.filter(at -> at.isAfter(Instant.now().minus(props.emailChangeReauthWindow()))).isPresent();
	}

	/**
	 * Consumes the token, swaps the email, signs out every other session and tells the old address. If the address
	 * was taken in the meantime, everything rolls back and the token stays usable.
	 *
	 * @param authUserId the signed-in user making the request, or null
	 * @param sessionId their {@code sid}: kept signed in when they are the token's user
	 * @throws InvalidEmailTokenException unknown, expired, used or replaced token
	 * @throws AccountService.DuplicateEmailException another account took the address
	 */
	@Transactional
	void confirm(String raw, UUID authUserId, UUID sessionId) {
		var token = changes.findByTokenHash(TokenService.hash(raw))
				.filter(t -> t.getUsedAt() == null && t.getExpiresAt().isAfter(Instant.now()))
				.orElseThrow(() -> {
					log.info("Email change refused: unknown, expired or used token");
					return new InvalidEmailTokenException();
				});
		if (changes.markUsed(token.getId()) == 0) {
			log.info("Email change refused: token {} was used concurrently", token.getId());
			throw new InvalidEmailTokenException();
		}
		log.info("Email changed for user {}: other sessions revoked", token.getUserId());
		var oldEmail = accounts.get(token.getUserId()).email();
		accounts.changeEmail(token.getUserId(), token.getNewEmail());
		// null keeps none; a sid from another user's session matches none of this user's
		tokens.revokeOtherSessions(token.getUserId(), token.getUserId().equals(authUserId) ? sessionId : null);
		// ponytail: queued before commit; a commit that then fails sends a false alarm. Send after commit if that is seen
		mail.send(oldEmail, CHANGED_SUBJECT, """
				The email of your Colony account was just changed to %s, and every other device was signed out.

				If it wasn't you, someone else has access: sign in, change your password and set the email back.
				""".formatted(token.getNewEmail()));
	}

	static class SameEmailException extends RuntimeException {
	}

	static class ReauthRequiredException extends RuntimeException {
	}

	static class InvalidEmailTokenException extends RuntimeException {
	}
}
