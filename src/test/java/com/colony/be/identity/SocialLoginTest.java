package com.colony.be.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SocialLoginTest {

	static final String FE = "http://localhost:4200";
	static final String ISSUER = "http://localhost:8080";

	@Test
	void googleProfileUsesSubAndOnlyAVerifiedEmail() {
		var verified = SocialLogin.profile("google", Map.of("sub", "123", "email", "a@x.com", "email_verified", true, "name", "Ada", "picture", "https://p"));
		assertEquals(new SocialLogin.Profile("123", "a@x.com", null, "Ada", "https://p"), verified);
		var unverified = SocialLogin.profile("google", Map.of("sub", "123", "email", "a@x.com", "email_verified", false));
		assertEquals(null, unverified.verifiedEmail());
	}

	@Test
	void githubProfileUsesNumericIdLookedUpEmailAndLoginAsFallbackName() {
		var p = SocialLogin.profile("github", Map.of("id", 42, "login", "ada", "email", "public@x.com",
				SocialLogin.GITHUB_VERIFIED_EMAIL, "primary@x.com", "avatar_url", "https://a"));
		assertEquals(new SocialLogin.Profile("42", "primary@x.com", "ada", "ada", "https://a"), p);
		assertEquals(null, SocialLogin.profile("github", Map.of("id", 42, "email", "public@x.com")).verifiedEmail());
		assertEquals("Ada L", SocialLogin.profile("github", Map.of("id", 1, "login", "ada", "name", "Ada L")).name());
	}

	@Test
	void githubEmailIsThePrimaryVerifiedOne() {
		var emails = List.<Map<String, Object>>of(
				Map.of("email", "old@x.com", "primary", false, "verified", true),
				Map.of("email", "main@x.com", "primary", true, "verified", true));
		assertEquals(Optional.of("main@x.com"), SocialLogin.UserService.primaryVerifiedEmail(emails));
		assertEquals(Optional.empty(), SocialLogin.UserService.primaryVerifiedEmail(
				List.of(Map.of("email", "main@x.com", "primary", true, "verified", false))));
		assertEquals(Optional.empty(), SocialLogin.UserService.primaryVerifiedEmail(null));
	}

	@Test
	void continueOnlyGoesToColonyFeOrTheAuthorizeEndpoint() {
		assertTrue(SocialLogin.allowedContinue(FE + "/dashboard", FE, ISSUER));
		assertTrue(SocialLogin.allowedContinue(ISSUER + "/oauth2/authorize?client_id=cache", FE, ISSUER));
		assertFalse(SocialLogin.allowedContinue(null, FE, ISSUER));
		assertFalse(SocialLogin.allowedContinue("https://evil.example/", FE, ISSUER));
		assertFalse(SocialLogin.allowedContinue("http://localhost:4200@evil.example/", FE, ISSUER));
		assertFalse(SocialLogin.allowedContinue("http://localhost:4200.evil.example/", FE, ISSUER));
		assertFalse(SocialLogin.allowedContinue("//evil.example/", FE, ISSUER));
		assertFalse(SocialLogin.allowedContinue("/dashboard", FE, ISSUER));
		assertFalse(SocialLogin.allowedContinue(ISSUER + "/api/account/me", FE, ISSUER));
		assertFalse(SocialLogin.allowedContinue("not a uri", FE, ISSUER));
	}
}
