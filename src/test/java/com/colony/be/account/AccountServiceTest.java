package com.colony.be.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.colony.be.account.internal.User;
import com.colony.be.account.internal.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class AccountServiceTest {

	UserRepository users = mock(UserRepository.class);
	BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
	AccountService service = new AccountService(users, encoder);
	SignupRequest request = new SignupRequest("Ada", "  Ada@Example.COM ", "Passw0rd!", true);

	@Test
	void storesBcryptHashAndNormalizedEmail() {
		when(users.saveAndFlush(any(User.class))).thenAnswer(i -> i.getArgument(0));
		var saved = service.signup(request);
		assertEquals("ada@example.com", saved.email());
		var captor = org.mockito.ArgumentCaptor.forClass(User.class);
		org.mockito.Mockito.verify(users).saveAndFlush(captor.capture());
		assertNotEquals("Passw0rd!", captor.getValue().getPasswordHash());
		assertTrue(encoder.matches("Passw0rd!", captor.getValue().getPasswordHash()));
	}

	@Test
	void duplicateEmailIsReported() {
		when(users.saveAndFlush(any(User.class))).thenThrow(new DataIntegrityViolationException("dup"));
		assertThrows(AccountService.DuplicateEmailException.class, () -> service.signup(request));
	}

	@Test
	void authenticateMatchesNormalizedEmailAndPassword() {
		var user = new User("Ada", "ada@example.com", encoder.encode("Passw0rd!"));
		when(users.findByEmail("ada@example.com")).thenReturn(java.util.Optional.of(user));
		assertEquals("ada@example.com", service.authenticate(" ADA@example.com", "Passw0rd!").orElseThrow().email());
		assertTrue(service.authenticate("ada@example.com", "wrong").isEmpty());
	}

	@Test
	void authenticateRejectsUnknownEmailSocialOnlyUserAndOverlongPassword() {
		when(users.findByEmail(any())).thenReturn(java.util.Optional.empty());
		assertTrue(service.authenticate("nobody@example.com", "Passw0rd!").isEmpty());

		when(users.findByEmail("social@example.com")).thenReturn(java.util.Optional.of(new User("S", "social@example.com", null)));
		assertTrue(service.authenticate("social@example.com", "Passw0rd!").isEmpty());

		assertTrue(service.authenticate("ada@example.com", "é".repeat(40)).isEmpty()); // 80 bytes: BCrypt would throw
	}
}
