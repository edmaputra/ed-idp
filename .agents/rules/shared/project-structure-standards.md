---
description: "Maven module layout and package structure for ed-idp."
globs:
  - "**/pom.xml"
  - "**/*.java"
---

# Project Structure Standards

## 1. Maven Reactor Layout 🔴 MUST

`ed-idp` is a four-module Maven reactor:

| Module | Responsibility |
|---|---|
| `ed-idp-core` | OAuth 2.1/OIDC authorization server, vertical slices, tenancy, claims, tokens, audit, user self-service REST API |
| `ed-idp-ui` | Admin Console (Spring MVC + Thymeleaf + HTMX) with its own auto-configuration and security chain |
| `ed-idp-account-portal` | Standalone OAuth 2.1/OIDC client portal (port 9001) consuming the self-service REST API; no direct DB access |
| `ed-idp-e2e` | Selenide E2E browser and protocol tests; failsafe-bound `*E2EIT` classes |

- `ed-idp-account-portal` must not access the IdP database directly; it consumes only HTTP APIs
  from `ed-idp-core`.
- `ed-idp-ui` (Admin Console, co-packaged with core) currently uses its own `JdbcAdmin*` and
  `JdbcUserProfileService` JDBC services against the shared schema. New UI features should
  prefer core slice services/ports; the existing direct JDBC services are tracked as audited
  debt in `docs/standards/conformance-audit.md`.
- Cross-module contracts are HTTP APIs or Spring beans from `ed-idp-core`; do not reach into
  another module's internals.

## 2. `ed-idp-core` Vertical Slices 🔴 MUST

Every top-level package under `io.github.edmaputra.edidp` is a Spring Modulith
`@ApplicationModule` declared in its `package-info.java` with an explicit
`allowedDependencies` list:

```java
// ✅ GOOD
@ApplicationModule(allowedDependencies = { "users", "tenancy" })
package io.github.edmaputra.edidp.claims;
```

Rules:

- Add or change a slice's `allowedDependencies` in the same PR as the code referencing the new
  slice, and keep it minimal.
- Keep dependency direction acyclic. `ApplicationModules.verify()` must stay green.
- Package-private types stay inside the slice; types used by other slices are `public` and
  documented.
- Slices: `tenancy`, `users`, `shared`, `oauth`, `clients`, `authorization`, `consent`,
  `claims`, `tokens`, `audit`, `keys`.

## 3. Cross-Cutting Concerns 🔴 MUST

- Tenant resolution lives in `tenancy`; use `TenantContext` from there.
- Audit logging lives in `audit`; depend on `AuditEventPort`, not concrete adapters.
- Security wiring lives in `oauth`; other modules must not declare their own security filter
  chains in `ed-idp-core` (`ed-idp-ui` owns only its Admin Console chain).

## 4. Resource & Test Placement 🟡 SHOULD

- Liquibase changelogs: `ed-idp-core/src/main/resources/db/changelog/**.yaml`; register new
  files in `db.changelog-master.yaml`.
- Thymeleaf templates: `src/main/resources/templates/`; static assets: `src/main/resources/static/`.
- Tests mirror production packages (`src/test/java/<same package>`).
- E2E page objects live in `io.github.edmaputra.edidp.e2e.pages`; tests in `e2e.ui` or
  `e2e.protocol`.

## 5. Structure Map 🟢 MAY

`.agents/project-structure.json` is a git-ignored local cache. It may be regenerated with
`python3 .agents/scripts/scan-structure.py --force` when the script is present; never commit it.
