# 3. One stateless session shared by the website and the OIDC provider

- **Status:** Accepted
- **Date:** 2026-12-22

## Context
Colony tools, starting with Cache, need a shared login built on a standard protocol, so `colony-be` becomes an OpenID Connect provider (Spring Authorization Server). The website (`colony-fe`) already has its own login: an HS256 `access_token` cookie (15 min) plus a rotating `refresh_token` cookie scoped to `/api/auth`, with no server session (#6, #14). A user who is signed in on the website should not have to log in again when a tool sends them to `/oauth2/authorize`. The login form must stay the `colony-fe` one, not a page rendered by the server.

## Decision
- **One session: the website's cookie.** The authorization server has its own filter chain (`identity/OidcConfig`, `@Order(1)`, matched to its endpoints only). That chain runs the same `AccessTokenFilter` as the API chain. A browser that reaches `/oauth2/authorize` with a valid `access_token` cookie (sent because it is a top-level GET and the cookie is `SameSite=Lax`) is the signed-in user. There is no `HttpSession` anywhere, and both chains are `STATELESS`.
- **Login handoff.** A signed-out browser at `/oauth2/authorize` is sent to `colony.oidc.login-url` (`colony-fe /login`) with `?continue=<the full authorize URL>`. After a normal login, `colony-fe` navigates to `continue` and the authorize request runs again, this time signed in. `colony-fe` must only follow `continue` URLs that start with the issuer, so the login page cannot become an open redirect.
- **No consent screen.** Colony tools are first-party (`require-authorization-consent: false`). The consent table exists for when third-party clients arrive.
- **End session.** `/connect/logout` validates `id_token_hint` and `post_logout_redirect_uri`, then sends the browser to `colony.oidc.logout-url` (`colony-fe /logout`) with `?continue=<post_logout_redirect_uri>`. That page calls `POST /api/auth/logout`, which revokes the refresh token family and clears both cookies, then follows `continue`. The work is split this way because the `refresh_token` cookie is scoped to `/api/auth` and never reaches `/connect/logout`.
- **Separate keys.** The website cookie stays on HS256 (`TokenService`). OIDC ID and access tokens use RS256 with a key from `colony.oidc.signing-key`, published at `/oauth2/jwks`.
- **Authorizations in Postgres.** Codes, tokens and consents go in `oauth2_authorization` and `oauth2_authorization_consent` (JDBC), so they survive restarts and work on more than one instance. Clients come from configuration, so there is no client table.

## Consequences
- Signing in on the website signs you in to every tool, and logging out through any tool logs you out of the website too.
- `auth_time` in ID tokens is when the current `access_token` cookie was issued (at login or at a refresh), not the original login. Supporting `max_age` would mean carrying the login time through the refresh family.
- The authorize flow depends on `colony-fe` honouring `?continue=` on `/login` and providing `/logout?continue=`.
- Google and GitHub sign-in (#3, part 3) only has to set the same cookies to share this session.
