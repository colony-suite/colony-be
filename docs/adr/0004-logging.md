# 4. Logging: console in dev, files in prod

- **Status:** Accepted
- **Date:** 2026-12-26

## Context
We need logs that a developer can read right away and an operator can find after a restart or redeploy. Every line of a request has to be traceable back to that request, and disk use has to stay bounded.

## Decision
- All code logs through SLF4J (Lombok `@Slf4j`), with Logback underneath. The config is in `src/main/resources/logback-spring.xml`.
- There is one pattern: ISO 8601 timestamp with time zone, level, thread, request id, short logger name, message. It's coloured on the console and plain in files.
- `RequestIdFilter` (`shared/web`) takes a safe `X-Request-Id` (at most 64 characters of `[A-Za-z0-9-]`) or generates a UUID. It puts the id in the MDC as `requestId` and returns it in the response header.
  The id also follows work to other threads: `shared/logging/MdcTaskDecorator` is applied to Boot's task executor (`@Async`, `@ApplicationModuleListener`), and `MdcTaskDecorator.wrap` covers raw virtual threads. An unhandled exception is logged by the filter while the id is still set, and Tomcat's own copy of that line, which has no id, is turned off.
- **Every profile except `prod` logs to the console only.** The terminal or IDE already keeps that output, so dev log files would pile up unread.
- **`prod` logs to files only**, with no console appender:
  - The directory is `logging.file.path` (env `LOG_PATH`). It defaults to `/var/log/colony-be/`, the standard Linux place for service logs, outside the app folder, so redeploys don't wipe it.
  - `colony-be.log` holds everything. `colony-be-error.log` holds `WARN` and above, so problems are quick to find.
  - Files roll daily and at 10 MB, and old files are gzipped (`colony-be.2026-12-19.0.log.gz`). They're kept 30 days with a 1 GB total cap. The cap applies to each file set separately, so the worst case on disk is about 2 GB.
- Levels and limits live in YAML (`logging.level.*` and `logging.logback.rollingpolicy.*`), so they can be changed through env vars without touching the XML. The defaults are `DEBUG`/`INFO` (app/rest) outside prod and `INFO`/`WARN` in prod.

## Consequences
- To try file logging locally, run the prod profile with `LOG_PATH=./logs`. `logs/` is git-ignored.
- Tests use the non-prod config, so they never write log files.
- Out of scope for now: JSON logs, log shipping (ELK, Loki), audit logs and OpenTelemetry tracing.
