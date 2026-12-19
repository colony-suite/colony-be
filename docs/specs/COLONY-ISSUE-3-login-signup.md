# COLONY-ISSUE-3: Login and signup backend

Source: issue #3 and the scope comment by Claude on it. Shared Colony account (website, Cache, other tools).
Stack: Java 25, Spring Boot 4.2, Spring Security, PostgreSQL, Flyway.

## Packages
- `com.colony.be.identity`: security config, cookies/tokens, OAuth2 login, rate limiting. No account logic.
- `com.colony.be.account`: users, linked identities, signup, `me`.

## Dependencies
- `spring-boot-starter-security`, `spring-boot-starter-security-oauth2-client` (Google, GitHub), `spring-boot-starter-security-test`.
- Email/password: Spring Security `PasswordEncoder` (BCrypt).

## Endpoints
| Method | Path | Notes |
|---|---|---|
| POST | `/api/auth/signup` | name, email, password, acceptedTerms. `201` profile. `400` per-field errors, `409` duplicate email |
| POST | `/api/auth/login` | email, password, keepLoggedIn. `200` profile + cookies. Generic `401` for any bad credential |
| POST | `/api/auth/refresh` | rotates refresh cookie, new access cookie. `401` clears cookies |
| POST | `/api/auth/logout` | revokes refresh token, clears cookies |
| GET | `/api/auth/me` | current user or `401` |
| GET | `/oauth2/authorization/{google,github}` | starts social login |

Public: signup, login, refresh, OAuth, `/actuator/health`, OpenAPI/Swagger (dev only). Everything else authenticated.

## Rules
- Email trimmed + lowercased, unique.
- Password: 8+ chars, lower, upper, digit, special. Stored as hash only; never logged.
- Wrong email and wrong password give the same `401` message.
- Failed-login rate limit per email/IP, limit configurable.
- Tokens only in `HttpOnly` cookies (never in body). Access token short-lived (default 15 min), cookie `Secure` except dev/localhost, `SameSite=Lax` (default, open question below).
- Refresh cookie `Path=/api/auth`. Lifetime 1 day, or 30 days with `keepLoggedIn`. Stored hashed server-side, single-use; reuse of a rotated token revokes its whole family.
- CSRF enabled (double-submit `XSRF-TOKEN` cookie + header).
- CORS and allowed redirect URLs per tool, from config.
- Security headers on; errors never leak stack traces. One JSON error format.

## Social login
- Google: scopes `openid,profile,email` (name and email only).
- GitHub: `read:user,user:email`; if email is private, use primary verified from `/user/emails`; none = clear error.
- First login creates the user; later logins reuse it.
- Verified provider email matching an existing account links to it. Unverified emails never link.
- Success: set same cookies, redirect to frontend URL. Failure: redirect to frontend login with an error code.
- Other tools (Cache) sign in via OpenID Connect against this account.

## Data (new Flyway migration, next `V<n>__auth.sql`)
- `users`: id, name, email (unique), password_hash (nullable), email_verified, created_at, updated_at.
- `linked_identities`: id, user_id, provider, provider_user_id; unique `(provider, provider_user_id)`.
- `refresh_tokens`: id, user_id, token_hash, family_id, expires_at, used/revoked, keep_logged_in.

## Config (env vars, no secrets in repo)
`SPRING_DATASOURCE_*`, `GOOGLE_CLIENT_ID/SECRET`, `GITHUB_CLIENT_ID/SECRET`, JWT signing secret, token lifetimes, cookie domain, frontend URL, CORS origins. `prod` fails fast if required values are missing. `dev`/`prod` profiles; Swagger off in prod.

## Tests
- Unit: hashing, duplicate email, account linking, refresh rotation + reuse detection.
- Integration (MockMvc/Testcontainers): signup, login (ok / wrong password / unknown email), me, refresh, logout, unauthorised, cookie flags. OAuth with a mocked provider.

## Out of scope
- `colony-fe` wiring (separate PR; document cookie names and error codes for it).
- Password reset, email verification for local signups, MFA.

## Open question
- Cookie `SameSite`: default `Lax` if frontend and API share a site; `None; Secure` if not (raises CSRF risk).
