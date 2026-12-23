package com.colony.be.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.colony.be.account.AccountService;
import com.colony.be.account.UserResponse;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;

class OidcTokenCustomizerTest {

	final AccountService accounts = mock(AccountService.class);
	final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
	final OidcTokenCustomizer customizer = new OidcTokenCustomizer(accounts, events);
	final UUID userId = UUID.randomUUID();
	final RegisteredClient client = RegisteredClient.withId("1").clientId("cache")
			.authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri("http://localhost/cb").build();

	JwtEncodingContext context(String tokenType, Set<String> scopes) {
		when(accounts.get(userId)).thenReturn(new UserResponse(userId, "Ada", "ada@example.com", true, null, null, true));
		return JwtEncodingContext.with(JwsHeader.with(SignatureAlgorithm.RS256), JwtClaimsSet.builder().subject(userId.toString()))
				.registeredClient(client)
				.principal(UsernamePasswordAuthenticationToken.authenticated(userId.toString(), null, List.of()))
				.authorizedScopes(scopes)
				.tokenType(new OAuth2TokenType(tokenType))
				.authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
				.build();
	}

	@Test
	void idTokenGetsClaimsPerScopeAndRecordsSignIn() {
		var ctx = context("id_token", Set.of(OidcScopes.OPENID, OidcScopes.PROFILE, OidcScopes.EMAIL));
		customizer.customize(ctx);

		var claims = ctx.getClaims().build().getClaims();
		assertEquals("Ada", claims.get("name"));
		assertEquals("ada@example.com", claims.get("email"));
		assertEquals(true, claims.get("email_verified"));
		var event = ArgumentCaptor.forClass(ToolSignedIn.class);
		verify(events).publishEvent(event.capture());
		assertEquals(userId, event.getValue().userId());
		assertEquals("cache", event.getValue().toolId());
	}

	@Test
	void withoutProfileOrEmailScopeOnlyTheIdIsShared() {
		var ctx = context("id_token", Set.of(OidcScopes.OPENID));
		customizer.customize(ctx);

		var claims = ctx.getClaims().build().getClaims();
		assertFalse(claims.containsKey("name"));
		assertFalse(claims.containsKey("email"));
		assertFalse(claims.containsKey("email_verified"));
	}

	@Test
	void accessTokenIsLeftAloneAndRecordsNothing() {
		var ctx = context("access_token", Set.of(OidcScopes.OPENID, OidcScopes.PROFILE, OidcScopes.EMAIL));
		customizer.customize(ctx);

		assertFalse(ctx.getClaims().build().getClaims().containsKey("email"));
		verify(events, never()).publishEvent(any());
	}
}
