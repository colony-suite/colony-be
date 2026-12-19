# CLAUDE.md

Colony backend (`colony-be`): Java 25, Spring Boot 4.2, PostgreSQL, Flyway, Gradle.

## Commands
- `./gradlew bootRun` run (auto-starts Postgres via `compose.yaml`)
- `./gradlew build` build + tests (needs Docker)
- Health: `GET /actuator/health` (public; everything else needs auth)
- Swagger UI: `/swagger-ui.html` (public; OpenAPI at `/v3/api-docs`)

## Layout
- `com.colony.be.identity`: login, tokens, security. Stricter review; keep it free of account logic.
- `com.colony.be.account`: account API.
- Schema changes only via new Flyway files in `src/main/resources/db/migration` (`V<n>__name.sql`); never edit applied ones. Hibernate is `validate`-only.

## Rules
- No secrets in the repo; config comes from env vars (`SPRING_DATASOURCE_*`, `GOOGLE_*`, `GITHUB_*`).
- Follow the org CONTRIBUTING.md (github.com/colony-suite/.github): branch from `develop` as `colony-issue-<n>-<kebab>`, PR into `develop` titled `COLONY-ISSUE-<n>: <Description>`, assigned to the author, short plain commit messages, one issue per branch.
- Add a test for new behaviour; keep changes small and focused.
