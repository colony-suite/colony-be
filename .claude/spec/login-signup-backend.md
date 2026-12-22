# Feature: Login and signup backend

- **Status:** Draft
- **Created:** 2026-12-19

## Problem / Motivation
The Pond scene forms in `colony-fe` need a real shared Colony account. One account has to work for the website, Cache and other Colony tools.

## Description
Spring Security backend in `colony-be` with email/password signup and login, Google and GitHub OAuth2 sign-in, and cookie-based access and refresh tokens. Other tools sign in with the same account through OpenID Connect.

## User Stories
- As a visitor, I sign up with name, email and password.
- As a user, I log in and out, and I can choose "Keep me logged in".
- As a user, I sign in with Google or GitHub and land on my existing account if the email matches.
- As a Colony tool such as Cache, I authenticate users against the shared account via OIDC.

## Requirements
- **Signup:** password rules are 8+ characters with a lowercase letter, an uppercase letter, a digit and a special character. Emails are unique (`409` on a duplicate). Passwords are stored as BCrypt hashes.
- **Login:** one generic `401` for any bad credential, and failed logins are rate-limited.
- **Tokens:** `HttpOnly` access and refresh cookies. The refresh token is stored hashed, rotated on use, and revokes its whole family if reused.
- **Logout:** `POST /api/auth/logout` revokes the refresh token and clears both cookies.
- **Social login:** Google asks only for name and email. GitHub falls back to `/user/emails` for a private email. Only a verified provider email links to an existing account.
- **Security:** CSRF is enabled (double-submit). CORS and redirect URLs are set per tool from config.
- **Data and config:** Flyway tables for `users`, linked identities and refresh tokens. Config comes from env vars, with `dev` and `prod` profiles.
- **Docs:** OpenAPI for the account endpoints.

## Non-Goals
- Frontend wiring (a separate PR)
- Password reset
- Email verification for local signups
- MFA

## Acceptance Criteria
- [ ] Signup, login, logout, refresh and `me` work and have integration tests that check the cookie flags.
- [ ] Social login links accounts and has tests with a mocked provider.
- [ ] Unit tests cover hashing, duplicate email, linking and token reuse detection.
- [ ] `./gradlew build` passes in CI.
- [ ] OpenAPI documents the account endpoints.

## Technical Notes
Java 25, Spring Boot 4.2, Postgres and Flyway. `identity` holds the security code and `account` holds the user logic. Add a new `V<n>__*.sql` migration and don't edit applied ones. Open question: cookie `SameSite`, which defaults to `Lax`.

## Points to Keep in Mind
None
