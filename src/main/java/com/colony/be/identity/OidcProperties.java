package com.colony.be.identity;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code colony.oidc.*}; defaults live in application.yml. */
@ConfigurationProperties("colony.oidc")
record OidcProperties(String loginUrl, String logoutUrl, String signingKey) {
}
