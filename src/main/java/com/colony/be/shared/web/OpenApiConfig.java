package com.colony.be.shared.web;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Base64;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springdoc.core.properties.SwaggerUiOAuthProperties;
import org.springdoc.core.providers.ObjectMapperProvider;
import org.springdoc.webmvc.ui.SwaggerIndexPageTransformer;
import org.springdoc.webmvc.ui.SwaggerIndexTransformer;
import org.springdoc.webmvc.ui.SwaggerWelcomeCommon;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.resource.ResourceTransformerChain;
import org.springframework.web.servlet.resource.TransformedResource;

/** API docs metadata plus Colony branding for Swagger UI (disabled in prod). */
@Configuration
@OpenAPIDefinition(info = @Info(title = "Colony Backend", version = "v1", description = """
		The shared Colony backend: one Colony account used by every Colony tool.

		- **Auth**: sign up, log in, refresh and log out. Sessions live in HttpOnly cookies \
		(`access_token`, `refresh_token`), so there is no bearer token to paste here.
		- **Account**: the signed-in user (`/api/auth/me`).
		- **Tools**: the public catalogue (`/api/tools`) and the tools this account has signed in to (`/api/account/tools`).

		Colony tools sign in through OpenID Connect (code + PKCE); discovery is at `/.well-known/openid-configuration`.

		Every POST needs the CSRF header `X-XSRF-TOKEN`, copied from the `XSRF-TOKEN` cookie. \
		This page sends it for you.

		Errors are always JSON: `{"error": "<code>", "fields": {...}}`.
		"""))
class OpenApiConfig {

	/** Replaces springdoc's own index transformer: same behaviour, plus our title, favicon and stylesheet injected inline. */
	@Bean
	SwaggerIndexTransformer colonySwaggerIndexTransformer(SwaggerUiConfigProperties ui, SwaggerUiOAuthProperties oauth,
			SwaggerWelcomeCommon welcome, ObjectMapperProvider mapper) throws IOException {
		// inline, so no extra public static paths are needed in SecurityConfig
		String css = read("swagger/colony.css").replace("COLONY_LOGO", dataUri("swagger/colony-lockup.svg"));
		String head = "<title>Colony Backend API</title><link rel=\"icon\" href=\"" + dataUri("swagger/colony-icon.svg")
				+ "\"><style>" + css + "</style></head>";
		return new SwaggerIndexPageTransformer(ui, oauth, welcome, mapper) {
			@Override
			public Resource transform(HttpServletRequest req, Resource res, ResourceTransformerChain chain) throws IOException {
				if (!"index.html".equals(res.getFilename())) {
					return super.transform(req, res, chain);
				}
				String html = res.getContentAsString(UTF_8)
						.replaceAll("<title>.*?</title>", "")
						.replaceAll("<link rel=\"icon\"[^>]*>", "")
						.replace("</head>", head);
				return new TransformedResource(res, html.getBytes(UTF_8));
			}
		};
	}

	private static String read(String path) throws IOException {
		return new ClassPathResource(path).getContentAsString(UTF_8);
	}

	private static String dataUri(String svgPath) throws IOException {
		return "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(new ClassPathResource(svgPath).getContentAsByteArray());
	}
}
