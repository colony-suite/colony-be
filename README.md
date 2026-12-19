# colony-be

Shared Colony backend: the single Colony account used by every tool (sign up, log in, sessions),
plus account management, tools dashboard, audit logs and feedback.

Java 25, Spring Boot 4.2, PostgreSQL, Flyway. Contributing: see the
[org CONTRIBUTING.md](https://github.com/colony-suite/.github/blob/main/CONTRIBUTING.md).

## Run locally

```sh
docker compose up -d      # Postgres 17 (optional: bootRun starts it for you)
./gradlew bootRun
curl localhost:8080/actuator/health
# Swagger UI: http://localhost:8080/swagger-ui.html
./gradlew build           # build + tests (needs Docker)
```

## Configuration

Nothing secret is committed. In dev, Spring Boot connects to the Compose database automatically.
Elsewhere set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`.
In prod also set `COLONY_JWT_SECRET` (32+ bytes; the app refuses to start without it). See `.env.example`.

Migrations live in `src/main/resources/db/migration` (Flyway, `V<n>__name.sql`).

## Layout

A package-by-feature modular monolith. Each direct subpackage of `com.colony.be` is a
[Spring Modulith](https://spring.io/projects/spring-modulith) module:

```
src/main/java/com/colony/be/
├── ColonyBeApplication.java
├── shared/      cross-cutting only (web/: JSON error format)
├── identity/    security config, login/refresh/logout, tokens (stricter review); internal/ holds refresh tokens
└── account/     users, signup, me; internal/ holds the entity and repository
```

Rules, checked on every build by `ModularityTests`:

- A module's public API sits at its root. Entities and repositories go in `<module>/internal/`,
  and no other module may import them.
- Modules talk only through another module's public service or application events
  (`@ApplicationModuleListener`). No module reads another module's tables. No dependency cycles.
- To add a module, copy the shape of `account`.

Dependency versions live in `gradle/libs.versions.toml`. Decisions are recorded in `docs/adr/`.
