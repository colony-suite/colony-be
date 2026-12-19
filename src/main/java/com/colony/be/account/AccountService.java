package com.colony.be.account;

import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AccountService {

	private final UserRepository users;
	private final PasswordEncoder encoder;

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

	UserResponse get(UUID id) {
		return users.findById(id).map(UserResponse::of).orElseThrow();
	}

	static class DuplicateEmailException extends RuntimeException {
	}
}
