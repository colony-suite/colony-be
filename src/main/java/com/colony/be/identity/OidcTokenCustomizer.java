package com.colony.be.identity;

import com.colony.be.account.AccountService;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.core.oidc.StandardClaimNames;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Puts name, email and email_verified in the ID token (per granted scope; userinfo copies them from there) and
 * records the tool sign-in. Transactional because {@code @ApplicationModuleListener} only fires on commit.
 */
@Component
@RequiredArgsConstructor
class OidcTokenCustomizer implements OAuth2TokenCustomizer<JwtEncodingContext> {

	private final AccountService accounts;
	private final ApplicationEventPublisher events;

	@Override
	@Transactional
	public void customize(JwtEncodingContext context) {
		if (!OidcParameterNames.ID_TOKEN.equals(context.getTokenType().getValue())) {
			return;
		}
		var user = accounts.get(UUID.fromString(context.getPrincipal().getName()));
		var scopes = context.getAuthorizedScopes();
		if (scopes.contains(OidcScopes.PROFILE)) {
			context.getClaims().claim(StandardClaimNames.NAME, user.name());
		}
		if (scopes.contains(OidcScopes.EMAIL)) {
			context.getClaims().claim(StandardClaimNames.EMAIL, user.email())
					.claim(StandardClaimNames.EMAIL_VERIFIED, user.emailVerified());
		}
		events.publishEvent(new ToolSignedIn(user.id(), context.getRegisteredClient().getClientId(), Instant.now()));
	}
}
