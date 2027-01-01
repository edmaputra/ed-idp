# ed-idp Agent Standards

Project-owned engineering rules for **ed-idp**, written for its actual architecture: a
multi-module Maven reactor with a Spring Modulith vertical-slice modular monolith in
`ed-idp-core`.

These rules are the source of truth referenced by [`AGENTS.md`](../AGENTS.md). They replace
the former `.agents` git submodule; no external standards repository is required.

## Severity

- 🔴 **MUST** — non-negotiable. A violation blocks merge or must be tracked as audited debt in
  [`docs/standards/conformance-audit.md`](../docs/standards/conformance-audit.md).
- 🟡 **SHOULD** — strong default; deviations need a reason in the PR.
- 🟢 **MAY** — optional style preference.

## Rule Index

### Shared

| Rule | Focus |
|---|---|
| [`rules/shared/git-and-ci-standards.md`](rules/shared/git-and-ci-standards.md) | Conventional Commits, branch naming, PR evidence, CI gates |
| [`rules/shared/project-structure-standards.md`](rules/shared/project-structure-standards.md) | Maven modules, package layout, `package-info.java` module declarations |

### Java / Kotlin (Spring Boot 4, Java 25)

| Rule | Focus |
|---|---|
| [`rules/java-kotlin/modulith-architecture.md`](rules/java-kotlin/modulith-architecture.md) | Vertical-slice slices, allowed dependencies, thin controllers, ports |
| [`rules/java-kotlin/clean-code.md`](rules/java-kotlin/clean-code.md) | Records, compact constructors, DI, null safety, Javadoc |
| [`rules/java-kotlin/testing-standards.md`](rules/java-kotlin/testing-standards.md) | Unit/slice vs E2E tiers, Page Objects, dynamic ports |
| [`rules/java-kotlin/logging-and-observability.md`](rules/java-kotlin/logging-and-observability.md) | SLF4J, MDC (`tenantId`), structured audit events, redaction |
| [`rules/java-kotlin/multi-tenancy-and-audit.md`](rules/java-kotlin/multi-tenancy-and-audit.md) | `TenantContext` `ScopedValue`, tenant-scoped persistence, audit trail |
| [`rules/java-kotlin/security-standards.md`](rules/java-kotlin/security-standards.md) | Filter-chain ordering, deny-by-default, secrets, CSRF, headers |
| [`rules/java-kotlin/database-standards.md`](rules/java-kotlin/database-standards.md) | Liquibase changelogs, JPA vs JDBC stores, indexes, test isolation |
| [`rules/java-kotlin/api-conventions.md`](rules/java-kotlin/api-conventions.md) | REST naming, OAuth error bodies, self-service API shapes |

## Enforcement Status

Mechanical enforcement today:

- Spring Modulith `ApplicationModules.of(Application.class).verify()` runs in
  `ed-idp-core` tests and fails the build on illegal cross-slice dependencies.
- CI runs `./mvnw clean verify -B` on every PR.
- CI checks relative Markdown links with `.github/scripts/check-doc-links.py`.
- JaCoCo coverage is reported per module; the coverage ratchet is configured in the root
  `pom.xml`.

Rules that cannot yet be checked mechanically are listed with their status in
[`docs/standards/conformance-audit.md`](../docs/standards/conformance-audit.md).
