package com.colony.be.identity;

import com.colony.be.account.AccountService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerProperties;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Google and GitHub sign-in. Spring's {@code oauth2Login} does the provider round trip (state, code exchange, ID token);
 * this turns its result into the same cookies as a password login and sends the browser back to colony-fe.
 * The HTTP session lives only for that round trip and is dropped at the end.
 */
// ponytail: the round trip keeps its state in the HTTP session, so several instances need sticky sessions; use a
// cookie-based AuthorizationRequestRepository if that ever matters
@Component
@RequiredArgsConstructor
class SocialLogin implements AuthenticationSuccessHandler, AuthenticationFailureHandler {

	static final String GOOGLE = "google";
	static final String GITHUB = "github";
	/** Added to the GitHub user's attributes: the primary verified address from /user/emails. */
	static final String GITHUB_VERIFIED_EMAIL = "colony_verified_email";
	static final String GITHUB_EMAILS_URL = "https://api.github.com/user/emails";
	static final String ERROR_EMAIL_UNVERIFIED = "email_unverified";
	static final String ERROR_ACCESS_DENIED = "access_denied";
	static final String ERROR_FAILED = "oauth_failed";
	static final String OIDC_AUTHORIZE_PATH = "/oauth2/authorize";
	private static final String CONTINUE_ATTRIBUTE = SocialLogin.class.getName() + ".continue";

	private final AccountService accounts;
	private final TokenService tokens;
	private final SessionCookies cookies;
	private final AuthProperties props;
	private final OAuth2AuthorizationServerProperties oidc;

	record Profile(String providerUserId, String verifiedEmail, String username, String name, String avatarUrl) {
	}

	static Profile profile(String provider, Map<String, Object> a) {
		return switch (provider) {
			case GOOGLE -> new Profile(str(a.get("sub")), Boolean.TRUE.equals(a.get("email_verified")) ? str(a.get("email")) : null,
					null, str(a.get("name")), str(a.get("picture")));
			case GITHUB -> new Profile(str(a.get("id")), str(a.get(GITHUB_VERIFIED_EMAIL)), str(a.get("login")),
					a.get("name") == null ? str(a.get("login")) : str(a.get("name")), str(a.get("avatar_url")));
			default -> throw new IllegalArgumentException("unknown provider " + provider);
		};
	}

	private static String str(Object o) {
		return o == null ? null : o.toString();
	}

	@Override
	public void onAuthenticationSuccess(HttpServletRequest req, HttpServletResponse res, Authentication auth) throws IOException {
		var target = popContinue(req);
		var token = (OAuth2AuthenticationToken) auth;
		var provider = token.getAuthorizedClientRegistrationId();
		var p = profile(provider, token.getPrincipal().getAttributes());
		AccountService.ProviderSignIn signIn;
		try {
			signIn = accounts.signInWithProvider(provider, p.providerUserId(), p.verifiedEmail(), p.username(), p.name(), p.avatarUrl());
		} catch (AccountService.NoVerifiedEmailException e) {
			res.sendRedirect(failureUrl(ERROR_EMAIL_UNVERIFIED, target));
			return;
		}
		var userId = signIn.user().id();
		if (signIn.revokeSessions()) {
			tokens.revokeOtherSessions(userId, null);
		}
		// ponytail: social sign-ins always "keep me logged in"; carry a keep flag through the round trip if colony-fe wants the choice
		var issued = tokens.issueRefreshToken(userId, true, SessionCookies.userAgent(req.getHeader(HttpHeaders.USER_AGENT)));
		cookies.issue(userId, issued.familyId(), issued.refreshToken(), true)
				.forEach((name, values) -> values.forEach(v -> res.addHeader(name, v)));
		res.sendRedirect(target != null ? target : props.frontendUrl() + "/dashboard");
	}

	/** Cancel at the provider, bad state, failed code exchange: back to the colony-fe login with an error code. */
	@Override
	public void onAuthenticationFailure(HttpServletRequest req, HttpServletResponse res, AuthenticationException ex) throws IOException {
		var denied = ex instanceof OAuth2AuthenticationException o && ERROR_ACCESS_DENIED.equals(o.getError().getErrorCode());
		res.sendRedirect(failureUrl(denied ? ERROR_ACCESS_DENIED : ERROR_FAILED, popContinue(req)));
	}

	private String failureUrl(String code, String target) {
		var url = props.frontendUrl() + "/login?error=" + code;
		return target == null ? url : url + "&" + OidcConfig.CONTINUE_PARAM + "=" + URLEncoder.encode(target, StandardCharsets.UTF_8);
	}

	/** The saved {@code continue} target, if any; ends the round-trip session either way. */
	private static String popContinue(HttpServletRequest req) {
		var session = req.getSession(false);
		if (session == null) {
			return null;
		}
		var target = (String) session.getAttribute(CONTINUE_ATTRIBUTE);
		session.invalidate();
		return target;
	}

	/**
	 * Spring's resolver for {@code /oauth2/authorization/{id}}, which also remembers an allowed {@code ?continue=}
	 * (a colony-fe page, or this server's OIDC authorize URL when a tool's sign-in sent the user to log in).
	 */
	OAuth2AuthorizationRequestResolver resolver(ClientRegistrationRepository clients) {
		var delegate = new DefaultOAuth2AuthorizationRequestResolver(clients,
				OAuth2AuthorizationRequestRedirectFilter.DEFAULT_AUTHORIZATION_REQUEST_BASE_URI);
		return new OAuth2AuthorizationRequestResolver() {
			@Override
			public OAuth2AuthorizationRequest resolve(HttpServletRequest req) {
				return remember(req, delegate.resolve(req));
			}

			@Override
			public OAuth2AuthorizationRequest resolve(HttpServletRequest req, String registrationId) {
				return remember(req, delegate.resolve(req, registrationId));
			}
		};
	}

	private OAuth2AuthorizationRequest remember(HttpServletRequest req, OAuth2AuthorizationRequest r) {
		if (r != null) {
			var target = req.getParameter(OidcConfig.CONTINUE_PARAM);
			if (allowedContinue(target, props.frontendUrl(), oidc.getIssuer())) {
				req.getSession().setAttribute(CONTINUE_ATTRIBUTE, target);
			} else {
				req.getSession().removeAttribute(CONTINUE_ATTRIBUTE);
			}
		}
		return r;
	}

	/** Same origin as colony-fe, or exactly this server's OIDC authorize endpoint. Anything else is ignored. */
	static boolean allowedContinue(String target, String frontendUrl, String issuer) {
		if (target == null) {
			return false;
		}
		try {
			var u = URI.create(target);
			var origin = origin(u);
			return origin.equals(origin(URI.create(frontendUrl)))
					|| (issuer != null && origin.equals(origin(URI.create(issuer))) && OIDC_AUTHORIZE_PATH.equals(u.getPath()));
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	private static String origin(URI u) {
		return (u.getScheme() + "://" + u.getRawAuthority()).toLowerCase(java.util.Locale.ROOT);
	}

	/** Loads the user as usual; for GitHub also looks up the primary verified email, since the profile one may be private or unverified. */
	static class UserService implements OAuth2UserService<OAuth2UserRequest, OAuth2User> {

		private final DefaultOAuth2UserService delegate = new DefaultOAuth2UserService();
		private final RestClient http = RestClient.create();

		@Override
		public OAuth2User loadUser(OAuth2UserRequest r) {
			var user = delegate.loadUser(r);
			if (!GITHUB.equals(r.getClientRegistration().getRegistrationId())) {
				return user;
			}
			List<Map<String, Object>> emails;
			try {
				emails = http.get().uri(GITHUB_EMAILS_URL).accept(MediaType.APPLICATION_JSON)
						.headers(h -> h.setBearerAuth(r.getAccessToken().getTokenValue()))
						.retrieve().body(new ParameterizedTypeReference<>() {
						});
			} catch (RestClientException e) {
				throw new OAuth2AuthenticationException(new OAuth2Error(ERROR_FAILED), e);
			}
			var attributes = new HashMap<>(user.getAttributes());
			primaryVerifiedEmail(emails).ifPresent(e -> attributes.put(GITHUB_VERIFIED_EMAIL, e));
			return new DefaultOAuth2User(user.getAuthorities(), attributes,
					r.getClientRegistration().getProviderDetails().getUserInfoEndpoint().getUserNameAttributeName());
		}

		static Optional<String> primaryVerifiedEmail(List<Map<String, Object>> emails) {
			return emails == null ? Optional.empty() : emails.stream()
					.filter(e -> Boolean.TRUE.equals(e.get("primary")) && Boolean.TRUE.equals(e.get("verified")))
					.map(e -> str(e.get("email"))).findFirst();
		}
	}
}
