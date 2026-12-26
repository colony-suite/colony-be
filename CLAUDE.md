# CLAUDE.md

Colony backend (`colony-be`): Java 25, Spring Boot 4.2, PostgreSQL, Flyway, Gradle.

## Commands
- `./gradlew bootRun` run (auto-starts Postgres via `compose.yaml`)
- `./gradlew build` build + tests (needs Docker)
- Health: `GET /actuator/health` 
- Swagger UI: `/swagger-ui.html` (OpenAPI at `/v3/api-docs`)

## Layout
Package-by-feature modular monolith; each direct subpackage of `com.colony.be` is a Spring Modulith module (see `docs/adr/0002-modular-monolith.md`).
- `identity`: security config, login/refresh/logout, tokens, rate limiting, OAuth, OIDC provider (`OidcConfig`, ADR 0003). Stricter review; keep it free of account logic (it calls `AccountService.authenticate`).
- `account`: users, signup, `me`.
- `tools`: tool catalogue and per-account tool sign-ins (listens to `identity.ToolSignedIn`).
- `shared`: cross-cutting code only (`shared/web` = JSON error format). No feature logic.

Module rules (enforced by `ModularityTests`, which runs on every build):
- Public API at the module root; entities and repositories in `<module>/internal/`. Never import another module's `internal`.
- Modules talk only via another module's public service or application events (`@ApplicationModuleListener`). No module reads another module's tables. No cycles.
- New module: copy the shape of `account`.
- Schema changes only via new Flyway files in `src/main/resources/db/migration` (`V<n>__name.sql`); never edit applied ones. Hibernate is `validate`-only.

## Rules
- No secrets in the repo; config comes from env vars (`SPRING_DATASOURCE_*`).
- Follow the org CONTRIBUTING.md (github.com/colony-suite/.github): branch from `develop` as `colony-issue-<n>-<kebab>`, PR into `develop` titled `COLONY-ISSUE-<n>: <Description>`, assigned to the author, short plain commit messages, one issue per branch.
- Keep changes small and focused.

## Logging
Setup and reasoning: `docs/adr/0004-logging.md`. Config: `src/main/resources/logback-spring.xml`. Levels, path and rolling limits: `application*.yml`.
- Outputs: every profile except `prod` logs to the console only. `prod` logs to files only (`colony-be.log` and `colony-be-error.log` for `WARN`+, under `LOG_PATH`, default `/var/log/colony-be`). Don't add a console appender to prod or files to dev.
- Log through SLF4J with Lombok `@Slf4j`. Never use `System.out` or Logback classes directly.
- Every new or changed service method logs, in the same style as `AccountService` and `TokenService`:
  - `DEBUG`: reads and lookups, and checks that run on every request ("Listing sessions of user {}").
  - `INFO`: every state change, logged once it has happened ("User {} linked {}"). Also every refused action, logged with its reason just before the throw or empty return ("Unlink {} refused for user {}: last sign-in method").
  - `WARN`: possible attacks or misconfig (refresh token reuse, a missing secret in dev).
  - `ERROR`: a failure we swallow that nobody else will see (mail send).
- Use `{}` placeholders, never string concatenation. One line per event, written as "<subject> <what happened>", with the reason after a colon.
- Log ids only: user id, session (family) id, provider, tool id, token row id, sizes and types. **Never log** passwords, raw or hashed tokens, cookies, secrets, `Authorization` headers, mail bodies (they hold links) or email addresses (PII). Log the user id instead.
- Pure helpers (static or no side effects) and private methods whose callers already log need no logs.
- Don't add the request id yourself. `shared/web/RequestIdFilter` puts it in the MDC, and the pattern prints it on every line.
- Work moved off the request thread loses the id unless it's carried over. `@Async` and `@ApplicationModuleListener` get it automatically through `shared/logging/MdcTaskDecorator`. Wrap a raw `Thread.ofVirtual().start(...)` or `Executor` task in `MdcTaskDecorator.wrap(...)`.
- Don't catch an exception just to log and rethrow it. `RequestIdFilter` logs every unhandled exception, with its stack trace and request id, at `ERROR`.
- Change levels through `logging.level.*` in YAML or env vars, never in `logback-spring.xml`.

## Tests
Every new feature or endpoint ships with both kinds of test, in the same PR:
- **Unit test** (`*Test`): service/domain logic in isolation (mocks, no Spring context, no DB). Cover the happy path and each rule or error branch.
- **Integration test** (`*IT`): `@SpringBootTest` + `MockMvc` against the Compose Postgres. For each endpoint cover success, validation errors (`400`), auth (`401`/`403`), and every other status it can return (`404`, `409`, ...). Assert the JSON error shape and any cookies/headers it sets.
- Tests mirror the main package (`account/AccountServiceTest`, `account/SignupIT`). Use unique test data (e.g. random emails) so tests don't depend on order.
- `./gradlew build` must pass before a PR is opened.
