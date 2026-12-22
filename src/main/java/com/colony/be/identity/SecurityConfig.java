package com.colony.be.identity;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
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

	@Bean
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
	CorsConfigurationSource corsConfigurationSource(@Value("${colony.cors.allowed-origins:}") List<String> origins) {
		var cors = new CorsConfiguration();
		cors.setAllowedOrigins(origins.stream().filter(o -> !o.isBlank()).toList());
		cors.setAllowedMethods(SecurityConstants.CORS_ALLOWED_METHODS);
		cors.setAllowedHeaders(SecurityConstants.CORS_ALLOWED_HEADERS);
		cors.setAllowCredentials(true);
		var source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration(SecurityConstants.CORS_PATH_PATTERN, cors);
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

		private final TokenService tokens;

		AccessTokenFilter(TokenService tokens) {
			this.tokens = tokens;
		}

		@Override
		protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
				throws java.io.IOException, jakarta.servlet.ServletException {
			var cookie = WebUtils.getCookie(req, SecurityConstants.ACCESS_COOKIE);
			if (cookie != null) {
				tokens.verifyAccessToken(cookie.getValue()).ifPresent(userId -> {
					var context = SecurityContextHolder.createEmptyContext();
					context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(userId.toString(), null, List.of()));
					SecurityContextHolder.setContext(context);
				});
			}
			chain.doFilter(req, res);
		}
	}
}
