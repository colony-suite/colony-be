# Feature: Modular repo structure

- **Status:** Draft
- **Created:** 2026-12-20
- **Issue:** [#5](https://github.com/colony-suite/colony-be/issues/5)

## Problem / Motivation
colony-be will grow into many features: identity, account, feedback, audit, dashboard and billing. Without set module boundaries it will drift into a tangled, layered codebase. That makes it hard to review and test, and hard to split a module out into its own service later.

## Description
Restructure colony-be as a package-by-feature modular monolith, with module boundaries enforced by Spring Modulith. Add standard open-source repo hygiene: ADRs, a Gradle version catalog, Dependabot, a PR template and an `.editorconfig`.

## User Stories
- As a contributor, I find everything for a feature in one package.
- As a reviewer, CI fails if a module reaches into another module's internals or creates a dependency cycle between modules.
- As a maintainer, I add a new module by copying an existing module's shape.

## Requirements
- Top-level packages under `com.colony.be` are `identity`, `account` and `shared`. `shared` holds cross-cutting code only, for example `shared/web/ApiExceptionHandler`.
- Each module exposes its public API at its root package. Entities and repositories go in `<module>/internal/`.
- Add `spring-modulith-starter-core` and `spring-modulith-starter-test`, plus a `ModularityTests` test that runs `ApplicationModules.of(ColonyBeApplication.class).verify()` in CI.
- Modules talk to each other only through the other module's public service or through application events (`@ApplicationModuleListener`). No module reads another module's tables.
- Move dependency versions to `gradle/libs.versions.toml`.
- Add `.github/dependabot.yml` (Gradle and GitHub Actions), `.github/pull_request_template.md` and `.editorconfig`.
- Add `docs/adr/` with ADRs `0001-flyway-migrations` and `0002-modular-monolith`.
- Tests mirror the main packages: `*Test` for unit tests and `*IT` for integration tests.
- Update the layout section of `CLAUDE.md` and of `README.md` with the module rules.

Target layout:
```
src/main/java/com/colony/be/
├── ColonyBeApplication.java
├── shared/            web/ (error format), config/
├── identity/          public API at root, internal/ for entities and repositories
└── account/           public API at root, internal/ for entities and repositories
```

## Non-Goals
- Microservices
- Hexagonal architecture or ports and adapters
- A multi-module Gradle build
- New features or behaviour changes
- Database schema changes

## Acceptance Criteria
- [ ] Packages are `identity`, `account` and `shared`. `ApiExceptionHandler` lives in `shared/web/`.
- [ ] Entities and repositories are in `<module>/internal/`. Only the public API sits at each module's root.
- [ ] `ModularityTests` runs `verify()`. CI fails if a module imports another module's `internal` package or if a dependency cycle is introduced.
- [ ] Dependency versions are in `gradle/libs.versions.toml`.
- [ ] `dependabot.yml`, `pull_request_template.md` and `.editorconfig` are added.
- [ ] `docs/adr/` has at least the two ADRs above.
- [ ] `CLAUDE.md` and `README.md` describe the module layout and rules.
- [ ] Behaviour is unchanged: all existing tests pass and `./gradlew build` is green in CI.

## Technical Notes
- Java 25 and Spring Boot 4.2. Choose a Spring Modulith version compatible with Boot 4.2.
- Move the existing `account` and `identity` classes into place rather than rewriting them.
- This lands as its own branch and PR (`colony-issue-5-modular-repo-structure` → `develop`). It touches files from PR #6, so it either merges after PR #6 or the auth branch rebases onto it.
- The existing modules are `identity` (security config, tokens, OAuth) and `account` (users, signup, `me`). Per `CLAUDE.md`, `identity` holds no account logic.

## Points to Keep in Mind
None
