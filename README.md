# colony-be

Shared Colony backend: the single Colony account used by every tool (sign up, log in, sessions),
plus account management, tools dashboard, audit logs and feedback.

Java 25, Spring Boot 4.2, PostgreSQL, Flyway. Contributing: see the
[org CONTRIBUTING.md](https://github.com/colony-suite/.github/blob/main/CONTRIBUTING.md).

## Run locally

```sh
docker compose up -d      # Postgres 17 + Mailpit (optional: bootRun starts them for you)
./gradlew bootRun
curl localhost:8080/actuator/health
# Swagger UI: http://localhost:8080/swagger-ui.html
./gradlew build           # build + tests (needs Docker)
```

## Configuration

Nothing secret is committed. In dev, Spring Boot connects to the Compose database automatically.
Elsewhere set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`.
In prod also set `COLONY_JWT_SECRET` (32+ bytes), `COLONY_OIDC_SIGNING_KEY` and `COLONY_ISSUER`; the app refuses
to start without them. See `.env.example`.

Mail (password reset emails) goes out over SMTP from `colony.mail.from` (`noreply@colony.com`). In dev it goes to
Mailpit from `compose.yaml` (SMTP `localhost:1025`): open http://localhost:8025 to read what was sent. In prod set
`SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME` and `SPRING_MAIL_PASSWORD` (STARTTLS, auth); the app
refuses to start without them. Reset links point at `COLONY_FE_URL` + `/reset-password`.

Migrations live in `src/main/resources/db/migration` (Flyway, `V<n>__name.sql`).

## Layout

A package-by-feature modular monolith. Each direct subpackage of `com.colony.be` is a
[Spring Modulith](https://spring.io/projects/spring-modulith) module:

```
src/main/java/com/colony/be/
├── ColonyBeApplication.java
├── shared/      cross-cutting only (web/: JSON error format)
├── identity/    security config, login/refresh/logout, tokens, OIDC provider (stricter review); internal/ holds refresh tokens
├── account/     users, signup, me; internal/ holds the entity and repository
└── tools/       tool catalogue (/api/tools) and per-account tool sign-ins (/api/account/tools)
```

Rules, checked on every build by `ModularityTests`:

- A module's public API sits at its root. Entities and repositories go in `<module>/internal/`,
  and no other module may import them.
- Modules talk only through another module's public service or application events
  (`@ApplicationModuleListener`). No module reads another module's tables. No dependency cycles.
- To add a module, copy the shape of `account`.

Dependency versions live in `gradle/libs.versions.toml`. Decisions are recorded in `docs/adr/`.

## Sign in with Google and GitHub

colony-fe links its buttons to `GET /oauth2/authorization/google` or `/oauth2/authorization/github`, optionally with
`?continue=<url>` (a colony-fe page, or this server's `/oauth2/authorize` URL when a tool's sign-in sent the user to log
in; anything else is ignored). The provider calls back to `/login/oauth2/code/{google|github}`. On success the backend
sets the same `access_token`/`refresh_token` cookies as password login ("keep me logged in") and redirects to
`continue` or `COLONY_FE_URL/dashboard`. On failure it redirects to `COLONY_FE_URL/login?error=<code>` (plus `continue` if
there was one): `access_denied` (cancelled at the provider), `email_unverified` (no verified email for a new
account), or `oauth_failed` (anything else, e.g. bad state).

The first sign-in creates the account from the provider's name, verified email and avatar; later ones find it through
`linked_identities`. A verified email that matches an existing account links to it. If that account had never
verified its email, linking clears its password and signs out its sessions (it can set a new one via forgot password).

**Google** (console.cloud.google.com → APIs & Services → Credentials → OAuth client ID, type "Web application"):
authorized redirect URIs `http://localhost:8080/login/oauth2/code/google` (dev) and
`https://<api host>/login/oauth2/code/google` (prod).

**GitHub** (github.com/settings/developers → OAuth Apps → New): authorization callback URL
`http://localhost:8080/login/oauth2/code/github` (dev); create a second app for prod with
`https://<api host>/login/oauth2/code/github` (a GitHub OAuth app has one callback URL).

When colony-fe proxies `/oauth2/authorization` and `/login/oauth2` (same origin, like `/api`), the redirect URI is
built from its host instead: register `http://localhost:4200/login/oauth2/code/{google|github}` for dev.

Put the IDs and secrets in `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, `GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET`
(`.env` in dev). In prod the app refuses to start without them. Behind a proxy, the redirect URI is built from the
request: set `server.forward-headers-strategy` for your proxy, and only if the proxy overwrites the client's
`X-Forwarded-*` headers (otherwise clients could spoof their IP, which the login rate limit uses).

## Colony tools: sign in with Colony (OIDC)

`colony-be` is an OpenID Connect provider. A tool is a standard OIDC client using the authorization code flow
with PKCE, so it can point at Keycloak, Authentik, Google or another provider instead.

What a tool needs:

| Setting       | Value                                                                 |
|---------------|-----------------------------------------------------------------------|
| Issuer        | `COLONY_ISSUER`, e.g. `https://id.colony.example` (discovery at `/.well-known/openid-configuration`) |
| Client ID     | the tool id, e.g. `cache`                                              |
| Client secret | the plain secret (sent with `client_secret_basic`)                    |
| Redirect URI  | one of the client's registered `redirect-uris`                         |
| Scopes        | `openid` plus `profile` (name) and/or `email` (email, email_verified) |
| PKCE          | required, `S256`                                                       |

Only `authorization_code` and `refresh_token` grants are accepted. Implicit, password and client credentials
are rejected. Tokens are RS256 and verified against `/oauth2/jwks`. `sub` is the Colony account id.
Endpoints: `/oauth2/authorize`, `/oauth2/token`, `/userinfo`, `/oauth2/jwks`, `/connect/logout`.

### Registering a client

Clients live in `application.yml` under `spring.security.oauth2.authorizationserver.client.<tool-id>`.
Copy the `cache` block. There is no client table. The client id must match the tool's `id` in
`colony.tools.catalogue`, which is how sign-ins show up on the dashboard. The secret is stored as a bcrypt hash:

```sh
htpasswd -bnBC 10 "" 'the-secret' | tr -d ':\n'   # -> COLONY_CACHE_CLIENT_SECRET
```

Browser origins of the `redirect-uris` are allowed (CORS) to call `/oauth2/token`, `/userinfo` and `/oauth2/jwks`.
Users who aren't signed in are sent to the `colony-fe` login (`COLONY_FE_URL/login?continue=...`). See
`docs/adr/0003-oidc-shared-session.md`.

### Signing key and rotation

`COLONY_OIDC_SIGNING_KEY` is an RSA private key in PKCS#8 PEM:

```sh
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048   # paste the whole PEM, newlines included
```

If it is blank (dev and tests only), a new key is generated on every start. The JWKS `kid` is the key's
thumbprint, so it stays the same across restarts. To rotate the key, set a new PEM and restart. JWKS then
serves only the new `kid`, and tools that see an unknown `kid` fetch JWKS again. Tokens signed with the old
key stop verifying, so access tokens (5 min) are refused until the tool refreshes them. Tools that keep
ID tokens around should validate them when they receive them, not later. The server holds one key at a
time. Zero-downtime rotation would also need the old public key published.
