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

- `com.colony.be.identity`: login, refresh, logout, access/refresh cookies, rate limiting (stricter review)
- `com.colony.be.account`: account API
