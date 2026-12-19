# 1. Flyway owns the database schema

- **Status:** Accepted
- **Date:** 2026-12-20

## Context
The schema has to be the same on every laptop, in CI and in production, and every change to it has to be reviewable. If Hibernate generates the schema, changes happen implicitly, can drop data, and nobody sees them in review.

## Decision
- Flyway applies versioned SQL files from `src/main/resources/db/migration`, named `V<n>__name.sql`.
- A migration that has been applied is never edited. Every change is a new file.
- Hibernate runs with `ddl-auto: validate`. It checks that the entities match the schema and never changes the schema itself.

## Consequences
- Every schema change shows up in a PR as plain SQL.
- Startup fails fast if an entity and the schema disagree.
- A fix to a bad migration is a new migration, not a rewrite.
