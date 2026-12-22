package com.colony.be.identity;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.oauth2.server.authorization.autoconfigure.servlet.OAuth2AuthorizationServerProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

@Configuration
@EnableConfigurationProperties(AuthProperties.class)
class SecurityConfig {

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	/** Everything outside the OIDC provider endpoints, which {@link OidcConfig} handles first. */
	@Bean
	@Order(2)
	SecurityFilterChain filterChain(HttpSecurity http, TokenService tokens) throws Exception {
		return http
				.cors(c -> {})
				// double-submit: JS reads the XSRF-TOKEN cookie and echoes it in X-XSRF-TOKEN
				.csrf(c -> c
						.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
						.csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
						// AccessTokenFilter signs the user in on every request; the default strategy would read that
						// as a new login and delete the XSRF-TOKEN cookie, so the browser's next POST got a 403
						.sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
				.addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
				.addFilterBefore(new AccessTokenFilter(tokens), AnonymousAuthenticationFilter.class)
				.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(a -> a
						.requestMatchers(SecurityConstants.PUBLIC_PATHS).permitAll()
						.anyRequest().authenticated())
				// both write JSON directly: no forward to /error, which would otherwise turn a CSRF 403 into a 401
				.exceptionHandling(e -> e
						.authenticationEntryPoint((req, res, ex) -> json(res, HttpServletResponse.SC_UNAUTHORIZED, SecurityConstants.UNAUTHORIZED_BODY))
						.accessDeniedHandler((req, res, ex) -> json(res, HttpServletResponse.SC_FORBIDDEN, SecurityConstants.FORBIDDEN_BODY)))
				.build();
	}

	private static void json(HttpServletResponse res, int status, String body) throws java.io.IOException {
		res.setStatus(status);
		res.setContentType(MediaType.APPLICATION_JSON_VALUE);
		res.getWriter().write(body);
	}

	@Bean
	CorsConfigurationSource corsConfigurationSource(@Value("${colony.cors.allowed-origins:}") List<String> origins,
			OAuth2AuthorizationServerProperties oidc) {
		var cors = new CorsConfiguration();
		cors.setAllowedOrigins(origins.stream().filter(o -> !o.isBlank()).toList());
		cors.setAllowedMethods(SecurityConstants.CORS_ALLOWED_METHODS);
		cors.setAllowedHeaders(SecurityConstants.CORS_ALLOWED_HEADERS);
		cors.setAllowCredentials(true);
		var source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration(SecurityConstants.CORS_PATH_PATTERN, cors);

		// a tool's browser code may call these from the origin it redirects back to, so derive origins from redirect URIs
		var tools = new CorsConfiguration();
		tools.setAllowedOrigins(oidc.getClient().values().stream()
				.flatMap(c -> c.getRegistration().getRedirectUris().stream())
				.map(URI::create).map(u -> u.getScheme() + "://" + u.getAuthority()).distinct().toList());
		tools.setAllowedMethods(SecurityConstants.CORS_ALLOWED_METHODS);
		tools.setAllowedHeaders(SecurityConstants.OIDC_CORS_ALLOWED_HEADERS);
		for (var path : SecurityConstants.OIDC_CORS_PATHS) {
			source.registerCorsConfiguration(path, tools);
		}
		return source;
	}

	/** Spring writes the CSRF cookie lazily; touching the token makes every response carry it. */
	static class CsrfCookieFilter extends OncePerRequestFilter {
		@Override
		protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
				throws java.io.IOException, jakarta.servlet.ServletException {
			((CsrfToken) req.getAttribute(CsrfToken.class.getName())).getToken();
			chain.doFilter(req, res);
		}
	}

	/** Signs the request in when it carries a valid access cookie; otherwise it stays anonymous and gets a 401 where auth is needed. */
	static class AccessTokenFilter extends OncePerRequestFilter {

		/** The request's refresh token family (the {@code sid} claim), when its access token has one. */
		static final String SESSION_ATTRIBUTE = AccessTokenFilter.class.getName() + ".session";

		private final TokenService tokens;

		AccessTokenFilter(TokenService tokens) {
			this.tokens = tokens;
		}

		@Override
		protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
				throws java.io.IOException, jakarta.servlet.ServletException {
			var cookie = WebUtils.getCookie(req, SecurityConstants.ACCESS_COOKIE);
			if (cookie != null) {
				tokens.verifyAccessToken(cookie.getValue()).ifPresent(t -> {
					// the authorization server reads auth_time from this factor.
					// ponytail: that is when the cookie was issued (login or refresh), not the original login; carry the
					// login time through the refresh family if a tool ever needs max_age
					var factor = FactorGrantedAuthority.withAuthority(FactorGrantedAuthority.PASSWORD_AUTHORITY).issuedAt(t.issuedAt()).build();
					var context = SecurityContextHolder.createEmptyContext();
					context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(t.userId().toString(), null, List.of(factor)));
					// a request attribute, not auth details: the authorization server serializes the Authentication into its tables
					if (t.sessionId() != null) {
						req.setAttribute(SESSION_ATTRIBUTE, t.sessionId());
					}
					SecurityContextHolder.setContext(context);
				});
			}
			chain.doFilter(req, res);
		}
	}
}
