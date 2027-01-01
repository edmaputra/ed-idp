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

| Rule / standard | Mechanical check | Runs |
|---|---|---|
| Slice dependency boundaries (`modulith-architecture.md` §1, `project-structure-standards.md` §2) | `ApplicationModules.of(Application.class).verify()` in `ApplicationTests`; `CoreArchitectureGuardrailsTests.sliceDependenciesRespectPackageInfoAllowedDependencies` (ArchUnit derived from each `package-info.java`, and every top-level slice directory must declare `package-info.java` with `allowedDependencies`) | `./mvnw test` |
| No field injection (`@Autowired`, `@Inject`, `@Resource`; `clean-code.md` §2) | `noFieldInjection` in `Core`, `Ui`, and `AccountPortal` `*ArchitectureGuardrailsTests` | `./mvnw test` |
| Controllers do not depend on repositories (`modulith-architecture.md` §2) | `controllersDoNotDependOnRepositories` in each module (covers Spring Data, `@Repository`, application repositories, and OAuth2 authorization-server repositories) | `./mvnw test` |
| UI controllers do not depend on repositories or JDBC (`api-conventions.md` §2, `modulith-architecture.md` §2) | `UiArchitectureGuardrailsTests.uiControllersDoNotDependOnJdbcOrRepositories` (blocks `Jdbc*` services, JDBC API packages, and repositories) | `./mvnw test` |
| No `System.out` / `System.err` / `printStackTrace()` (`clean-code.md` §3) | `noSystemOutOrPrintStackTrace` in each module | `./mvnw test` |
| Mandatory type-level Javadoc `@author edmaputra` + `@since` (`clean-code.md` §4) | `productionTypesHaveAuthorAndSinceJavadoc` in each module (Javac `DocTrees` parse of `src/main/java`, including nested types) | `./mvnw test` |
| Relative Markdown links | `.github/scripts/check-doc-links.py` | CI |
| Build, tests, and coverage floor | `./mvnw clean verify -B`; JaCoCo ratchet in root `pom.xml` | CI |

Architecture guardrails live in each module's base test package as
`*ArchitectureGuardrailsTests.java`. Each module keeps its own self-contained copy of the
shared rule predicates and Javadoc walker because Maven does not expose cross-module test
sources to the `test` lifecycle; keep the copies aligned when changing a rule. Rules that
cannot yet be checked mechanically (for example null-return discipline) are listed with their
status in [`docs/standards/conformance-audit.md`](../docs/standards/conformance-audit.md).
