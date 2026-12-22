package com.colony.be.identity;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcLogoutAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Colony as an OpenID Connect provider for Colony tools (code + PKCE). It shares the website's stateless session:
 * the same {@code access_token} cookie, read by the same {@link SecurityConfig.AccessTokenFilter}. See ADR 0003.
 */
@Slf4j
@Configuration
@EnableConfigurationProperties(OidcProperties.class)
class OidcConfig {

	static final String CONTINUE_PARAM = "continue";

	@Bean
	@Order(1)
	SecurityFilterChain authorizationServerFilterChain(HttpSecurity http, TokenService tokens, OidcProperties props) throws Exception {
		http.oauth2AuthorizationServer(as -> {
			http.securityMatcher(as.getEndpointsMatcher());
			as.oidc(oidc -> oidc.logoutEndpoint(l -> l.logoutResponseHandler(logoutHandler(props))));
		});
		var html = new MediaTypeRequestMatcher(MediaType.TEXT_HTML);
		html.setIgnoredMediaTypes(Set.of(MediaType.ALL));
		return http
				.cors(Customizer.withDefaults())
				.addFilterAfter(new SecurityConfig.AccessTokenFilter(tokens), SecurityContextHolderFilter.class) // before the AS endpoint filters
				.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(a -> a.anyRequest().authenticated())
				.oauth2ResourceServer(rs -> rs.jwt(Customizer.withDefaults())) // bearer access tokens for /userinfo
				.exceptionHandling(e -> e.defaultAuthenticationEntryPointFor(loginRedirect(props), html))
				.build();
	}

	/** Signed-out browser at /oauth2/authorize: off to the colony-fe login, which comes back here once signed in. */
	private static AuthenticationEntryPoint loginRedirect(OidcProperties props) {
		return (req, res, ex) -> {
			var url = req.getRequestURL() + (req.getQueryString() == null ? "" : "?" + req.getQueryString());
			res.sendRedirect(withContinue(props.loginUrl(), url));
		};
	}

	/**
	 * Hands logout to colony-fe, whose {@code POST /api/auth/logout} revokes the refresh token (that cookie is scoped
	 * to /api/auth, so it never reaches this endpoint). {@code post_logout_redirect_uri} is already checked against
	 * the client's registration by the time this runs.
	 */
	private static AuthenticationSuccessHandler logoutHandler(OidcProperties props) {
		return (req, res, auth) -> {
			var logout = (OidcLogoutAuthenticationToken) auth;
			String back = null;
			if (StringUtils.hasText(logout.getPostLogoutRedirectUri())) {
				var b = UriComponentsBuilder.fromUriString(logout.getPostLogoutRedirectUri());
				if (StringUtils.hasText(logout.getState())) {
					b.queryParam("state", logout.getState());
				}
				back = b.build().toUriString();
			}
			res.sendRedirect(back == null ? props.logoutUrl() : withContinue(props.logoutUrl(), back));
		};
	}

	private static String withContinue(String base, String target) {
		return base + (base.contains("?") ? "&" : "?") + CONTINUE_PARAM + "=" + URLEncoder.encode(target, StandardCharsets.UTF_8);
	}

	@Bean
	OAuth2AuthorizationService authorizationService(JdbcTemplate jdbc, RegisteredClientRepository clients) {
		return new JdbcOAuth2AuthorizationService(jdbc, clients);
	}

	@Bean
	OAuth2AuthorizationConsentService authorizationConsentService(JdbcTemplate jdbc, RegisteredClientRepository clients) {
		return new JdbcOAuth2AuthorizationConsentService(jdbc, clients);
	}

	/** Signs ID and access tokens (RS256) and is published at /oauth2/jwks. The website cookie stays on HS256. */
	@Bean
	JWKSource<SecurityContext> jwkSource(OidcProperties props) throws GeneralSecurityException, JOSEException {
		return new ImmutableJWKSet<>(new JWKSet(rsaKey(props.signingKey())));
	}

	// ponytail: one key at a time (rotation = new key + restart, see README); publish the old public key too if
	// zero-downtime rotation is ever needed
	static RSAKey rsaKey(String pem) throws GeneralSecurityException, JOSEException {
		RSAPrivateCrtKey priv;
		RSAPublicKey pub;
		if (pem == null || pem.isBlank()) {
			log.warn("colony.oidc.signing-key is not set: using a random key, so OIDC tokens break on restart (dev only)");
			var gen = KeyPairGenerator.getInstance("RSA");
			gen.initialize(2048);
			var pair = gen.generateKeyPair();
			priv = (RSAPrivateCrtKey) pair.getPrivate();
			pub = (RSAPublicKey) pair.getPublic();
		} else {
			var der = Base64.getMimeDecoder().decode(pem.replaceAll("-----[A-Z ]+-----", ""));
			var rsa = KeyFactory.getInstance("RSA");
			priv = (RSAPrivateCrtKey) rsa.generatePrivate(new PKCS8EncodedKeySpec(der));
			pub = (RSAPublicKey) rsa.generatePublic(new RSAPublicKeySpec(priv.getModulus(), priv.getPublicExponent()));
		}
		return new RSAKey.Builder(pub).privateKey(priv).keyIDFromThumbprint().build();
	}
}
