package com.colony.be.account;

import com.colony.be.account.internal.User;
import com.colony.be.account.internal.UserRepository;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AccountService {

	/** BCrypt only reads 72 bytes and Spring rejects longer input, so longer passwords can never match. */
	private static final int BCRYPT_MAX_BYTES = 72;

	private final UserRepository users;
	private final PasswordEncoder encoder;
	/** Checked when the email is unknown so both failure paths cost one BCrypt round (no timing oracle). */
	private final String dummyHash;

	AccountService(UserRepository users, PasswordEncoder encoder) {
		this.users = users;
		this.encoder = encoder;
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

	/** The user by id; throws if there is none. Used by {@code identity} for OIDC claims. */
	public UserResponse get(UUID id) {
		return users.findById(id).map(UserResponse::of).orElseThrow();
	}

	static class DuplicateEmailException extends RuntimeException {
	}
}
