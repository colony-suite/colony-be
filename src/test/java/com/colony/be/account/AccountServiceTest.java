package com.colony.be.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
}
