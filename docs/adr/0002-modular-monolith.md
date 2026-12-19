# 2. Package-by-feature modular monolith, enforced by Spring Modulith

- **Status:** Accepted
- **Date:** 2026-12-20

## Context
colony-be will grow to cover identity, account, feedback, audit, dashboard and billing. A codebase split into controller, service and repository layers mixes features together. Modules get tangled, reviews get harder, and splitting a module into its own service later becomes expensive. Microservices or a multi-module Gradle build would cost too much at this size.

## Decision
- There is one deployable. Each direct subpackage of `com.colony.be` is a module: `identity`, `account` and `shared`.
- A module's public API sits at its root package. Entities and repositories go in `<module>/internal/`.
- Modules talk to each other only through another module's public service or through application events (`@ApplicationModuleListener`). A module never reads another module's tables.
- `shared` holds cross-cutting code only, such as the JSON error format in `shared/web`. It holds no feature logic.
- `ModularityTests` runs `ApplicationModules.of(ColonyBeApplication.class).verify()` on every build. The build fails if a module accesses another module's internals or if modules depend on each other in a cycle.

## Consequences
- Everything for one feature lives in one package, and a new module copies the shape of `account`.
- A boundary violation fails CI instead of relying on review to catch it.
- Types used across modules must be public at a module's root. That can mean small DTOs instead of passing entities around.
- A module can later move to its own service along an interface that already exists.
