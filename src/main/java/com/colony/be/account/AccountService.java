package com.colony.be.account;

import com.colony.be.account.internal.User;
import com.colony.be.account.internal.UserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

	/** BCrypt only reads 72 bytes and Spring rejects longer input, so longer passwords can never match. */
	private static final int BCRYPT_MAX_BYTES = 72;

	private final UserRepository users;
	private final PasswordEncoder encoder;
	private final ApplicationEventPublisher events;
	/** Checked when the email is unknown so both failure paths cost one BCrypt round (no timing oracle). */
	private final String dummyHash;

	AccountService(UserRepository users, PasswordEncoder encoder, ApplicationEventPublisher events) {
		this.users = users;
		this.encoder = encoder;
		this.events = events;
		this.dummyHash = encoder.encode(UUID.randomUUID().toString());
	}

	public static String normalize(String email) {
		return email.trim().toLowerCase(Locale.ROOT);
	}

	UserResponse signup(SignupRequest r) {
		var user = new User(r.name().trim(), normalize(r.email()), encoder.encode(r.password()));
		try {
			return UserResponse.of(users.saveAndFlush(user));
		} catch (DataIntegrityViolationException e) {
			// the unique constraint on email is the source of truth, so there is no check-then-insert race
			throw new DuplicateEmailException();
		}
	}

	/** The user if email and password match; empty for any bad credential, without saying which part was wrong. */
	public Optional<UserResponse> authenticate(String email, String password) {
		if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
			return Optional.empty();
		}
		var user = users.findByEmail(normalize(email)).filter(u -> u.getPasswordHash() != null);
		if (user.isEmpty()) {
			encoder.matches(password, dummyHash);
			return Optional.empty();
		}
		return user.filter(u -> encoder.matches(password, u.getPasswordHash())).map(UserResponse::of);
	}

	/** The user by id; throws {@link NoSuchElementException} if there is none (e.g. deleted, access token not yet expired). */
	public UserResponse get(UUID id) {
		return users.findById(id).map(UserResponse::of).orElseThrow();
	}

	@Transactional
	UserResponse updateProfile(UUID id, UpdateProfileRequest r) {
		var user = users.findById(id).orElseThrow();
		var name = r.name() == null ? user.getName() : r.name().trim();
		var avatar = r.avatarUrl() == null ? user.getAvatarUrl() : r.avatarUrl().isEmpty() ? null : r.avatarUrl();
		user.updateProfile(name, avatar);
		return UserResponse.of(user);
	}

	/** The user with this email (any case), or empty. */
	public Optional<UserResponse> findByEmail(String email) {
		return users.findByEmail(normalize(email)).map(UserResponse::of);
	}

	/**
	 * Stores a new password without checking the old one: for a verified reset ({@code identity}), which also revokes
	 * the sessions. Also gives a Google/GitHub-only user a first password.
	 */
	@Transactional
	public void resetPassword(UUID id, String newPassword) {
		users.findById(id).orElseThrow().changePassword(encoder.encode(newPassword));
	}

	/** Checks the current password, then stores the new one. Revoking other sessions is the caller's job ({@code identity}). */
	@Transactional
	public void changePassword(UUID id, String currentPassword, String newPassword) {
		var user = checkPassword(id, currentPassword);
		user.changePassword(encoder.encode(newPassword));
	}

	/** Checks the password and deletes the user; tokens, linked identities and tool sign-ins go with it (ON DELETE CASCADE). */
	@Transactional
	public void delete(UUID id, String password) {
		users.delete(checkPassword(id, password));
		events.publishEvent(new AccountDeleted(id, Instant.now()));
	}

	// ponytail: a social-only user (no password) can't pass this; accept a fresh login instead once social login exists (#3)
	private User checkPassword(UUID id, String password) {
		var user = users.findById(id).orElseThrow();
		if (user.getPasswordHash() == null || password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES
				|| !encoder.matches(password, user.getPasswordHash())) {
			throw new InvalidPasswordException();
		}
		return user;
	}

	static class DuplicateEmailException extends RuntimeException {
	}

	/** The given current password is wrong. */
	public static class InvalidPasswordException extends RuntimeException {
	}
}
