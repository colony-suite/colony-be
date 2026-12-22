# CLAUDE.md

Colony backend (`colony-be`): Java 25, Spring Boot 4.2, PostgreSQL, Flyway, Gradle.

## Commands
- `./gradlew bootRun` run (auto-starts Postgres via `compose.yaml`)
- `./gradlew build` build + tests (needs Docker)
- Health: `GET /actuator/health` 
- Swagger UI: `/swagger-ui.html` (OpenAPI at `/v3/api-docs`)

## Layout
- `com.colony.be.identity`: login, refresh, logout, tokens, rate limiting. Stricter review; keep it free of account logic (it asks `AccountService.authenticate`).
- `com.colony.be.account`: account API.
- Schema changes only via new Flyway files in `src/main/resources/db/migration` (`V<n>__name.sql`); never edit applied ones. Hibernate is `validate`-only.

## Rules
- No secrets in the repo; config comes from env vars (`SPRING_DATASOURCE_*`).
- Follow the org CONTRIBUTING.md (github.com/colony-suite/.github): branch from `develop` as `colony-issue-<n>-<kebab>`, PR into `develop` titled `COLONY-ISSUE-<n>: <Description>`, assigned to the author, short plain commit messages, one issue per branch.
- Keep changes small and focused.

## Tests
Every new feature or endpoint ships with both kinds of test, in the same PR:
- **Unit test** (`*Test`): service/domain logic in isolation (mocks, no Spring context, no DB). Cover the happy path and each rule or error branch.
- **Integration test** (`*IT`): `@SpringBootTest` + `MockMvc` against the Compose Postgres. For each endpoint cover success, validation errors (`400`), auth (`401`/`403`), and every other status it can return (`404`, `409`, ...). Assert the JSON error shape and any cookies/headers it sets.
- Tests mirror the main package (`account/AccountServiceTest`, `account/SignupIT`). Use unique test data (e.g. random emails) so tests don't depend on order.
- `./gradlew build` must pass before a PR is opened.
