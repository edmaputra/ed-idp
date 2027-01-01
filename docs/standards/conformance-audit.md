# Standards Conformance Audit — Baseline

- **Date:** 2026-12-27
- **Scope:** production Java sources across `ed-idp-core`, `ed-idp-ui`, `ed-idp-account-portal` (134 main source files as of 2027-01-01, excluding `package-info.java`), Liquibase changelogs, and project documentation.
- **Ruleset:** [`.agents/rules/`](../../.agents/rules/) (project-owned, introduced in the same baseline).
- **Policy:** rules apply strictly to new/changed code; existing violations below are tracked as GitHub issues by severity. `MUST` rules are either mechanically checked or listed here as audited debt.

## Summary

| Severity | Open issues | Areas |
|---|---|---|
| High | #21 | Profile-attribute tenant uniqueness *(H1 / #25 resolved via explicit Admin Console role matchers; H3 / #22 resolved via signing-key rotation slice 001)* |
| Medium | #20 | Direct JDBC across module/slice boundaries |
| Low | #24 | Redundant `@Autowired` annotations, filter-chain ordering comment, style consistency |

## Compliant checks performed

| Check | Result |
|---|---|
| Type-level Javadoc with `@author edmaputra` and `@since` on every main type (including nested types) | ✅ all top-level and nested types; enforced by `*ArchitectureGuardrailsTests` |
| No `System.out` / `System.err` / `printStackTrace()` in main sources | ✅ none found; enforced by `*ArchitectureGuardrailsTests` |
| No field injection (`@Autowired`, `@Inject`, `@Resource` on fields) | ✅ none found; enforced by `*ArchitectureGuardrailsTests` (8 constructor annotations are redundant, see #24) |
| No wildcard imports / raw secrets in source | ✅ spot-checked, no findings |
| Spring Modulith slice verification test exists (`ApplicationTests.verifyModularStructure`) | ✅ present; runs under `./mvnw test` |
| Cross-slice dependencies match `package-info.java` `allowedDependencies` | ✅ enforced by `CoreArchitectureGuardrailsTests` (ArchUnit); missing `package-info.java` on a top-level slice fails |
| Controllers do not depend on repositories | ✅ enforced by `*ArchitectureGuardrailsTests` (Spring Data, `@Repository`, application repositories, and OAuth2 authorization-server repositories); consent client lookup moved behind `ConsentClientService`; UI controllers also cannot depend on `Jdbc*`/JDBC/repository types |
| Liquibase master includes IAM + IDP changelogs, no Flyway usage | ✅ verified in `application.properties`, changelogs, and docs truth pass |
| E2E tests isolated in `ed-idp-e2e` (Failsafe `*E2EIT`, Page Objects) | ✅ 5 suites, all under `e2e.ui` / `e2e.protocol` |
| Relative Markdown links resolve | ✅ 0 broken; enforced by `.github/scripts/check-doc-links.py` in CI |

## Findings (audited debt)

### High

| ID | Issue | Rule | Finding |
|---|---|---|---|
| H1 | [#25](https://github.com/edmaputra/ed-idp/issues/25) | `security-standards.md` §1 | ✅ **Resolved** by #25: `UiSecurityConfig` requires `ROLE_ADMIN` for clients, users, RBAC, tenants, signing-key, and `/api/**` management routes (explicit matchers before a deny-by-default fallback), while the dashboard landing (`/admin`, `/admin/dashboard`) and `/profile/**` remain accessible to `ROLE_ADMIN` and `ROLE_USER` (preserving existing login/E2E flows). Covered by `UiSecurityAuthorizationIntegrationTests`, `UiSecurityCustomBasePathIntegrationTests`, and `AdminSigningKeyControllerTests`. |
| H2 | [#21](https://github.com/edmaputra/ed-idp/issues/21) | `multi-tenancy-and-audit.md` §3 | `user_profile_attributes` unique constraint `ux_user_profile_attribute_key (username, attribute_key)` omits `tenant_id`, so two tenants sharing a username conflict on attribute keys. |
| H3 | [#22](https://github.com/edmaputra/ed-idp/issues/22) | `multi-tenancy-and-audit.md` §3 | ✅ **Resolved** by signing-key rotation slice 001: persisted per-tenant encrypted keys, `NEXT → ACTIVE → RETIRED` lifecycle, tenant-aware `JWKSource`/JWKS/`kid` wiring, admin status/rotate endpoints, `KEY_PROVISIONED`/`KEY_ROTATED` audit events, and grace-expiry integration test. See [Feature 17](../features/17-signing-key-rotation.md). |

### Medium

| ID | Issue | Rule | Finding |
|---|---|---|---|
| M1 | [#20](https://github.com/edmaputra/ed-idp/issues/20) | `modulith-architecture.md` §1/§2, `project-structure-standards.md` §1 | `JdbcAdmin*` / `JdbcUserProfileService` in `ed-idp-ui` query the shared schema directly; `users/DefaultUserSelfService` joins `iam_user` + `user_profiles` via raw SQL; `oauth/mfa/MfaChallengeService` mixes JDBC into slice logic. Intentional SAS decorators (`oauth/TenantAware*`) excluded. |
| M2 | [#23](https://github.com/edmaputra/ed-idp/issues/23) | `testing-standards.md`, `clean-code.md` | ✅ **Resolved** by #23: ArchUnit/Javac guardrails cover field injection (`@Autowired`/`@Inject`/`@Resource`), controller→repository boundaries, UI controller JDBC/repository dependencies, cross-slice dependencies from `package-info.java` (including missing slice declarations), `System.out`/`System.err`/`printStackTrace()`, and Javadoc `@author edmaputra`/`@since` on top-level and nested types across all three production modules; run by `./mvnw test`. Nested-type Javadoc and the consent client lookup service were fixed as part of the check rollout. |

### Low

| ID | Issue | Rule | Finding |
|---|---|---|---|
| L1 | [#24](https://github.com/edmaputra/ed-idp/issues/24) | `clean-code.md` §2 | 8 classes carry redundant `@Autowired` on a single constructor. |
| L2 | [#24](https://github.com/edmaputra/ed-idp/issues/24) | `clean-code.md` §2, `security-standards.md` §1 | `UiSecurityConfig` comment references `@Order(4)` for the default chain (actual `@Order(5)`); UI chain and user resource chain both use `@Order(3)` (disjoint matchers, but fragile). |
| L3 | — | `clean-code.md` §2 | Lombok (`@RequiredArgsConstructor`, `@Getter`, `@Builder`) and hand-written constructors/null-check guards are mixed across the codebase. Permitted by rule; consistency preferred when touching files. |
| L4 | — | `project-structure-standards.md` §5 | The optional `.agents/scripts/scan-structure.py` scanner referenced in `AGENTS.md` is not bundled (removed with the submodule); the structure-map cache is optional and not required by the build. |

## Rule-to-enforcement matrix

| Area | Mechanical check | Status |
|---|---|---|
| Slice dependency boundaries | `ApplicationModules.of(Application.class).verify()` in `ed-idp-core` tests; `CoreArchitectureGuardrailsTests` validates dependencies against each `package-info.java` | ✅ enforced |
| Build + unit/slice tests | `./mvnw clean verify -B` in CI | ✅ enforced |
| Coverage floor | JaCoCo ratchet in root `pom.xml` (see CI/quality baseline PR) | ✅ configured |
| Relative Markdown links | `.github/scripts/check-doc-links.py` in CI | ✅ enforced |
| Required status check on `main` | GitHub ruleset `PR Required to Main` requires `Build & Test (JDK 25 - temurin)` | ✅ configured |
| No field injection (`@Autowired`, `@Inject`, `@Resource`) | `noFieldInjection` in `*ArchitectureGuardrailsTests` | ✅ enforced |
| Controllers do not depend on repositories / UI controller dependencies | `controllersDoNotDependOnRepositories` in each module; `UiArchitectureGuardrailsTests.uiControllersDoNotDependOnJdbcOrRepositories` | ✅ enforced |
| No `System.out` / `System.err` / `printStackTrace()` | `noSystemOutOrPrintStackTrace` in `*ArchitectureGuardrailsTests` | ✅ enforced |
| Type-level Javadoc `@author`/`@since` (including nested types) | `productionTypesHaveAuthorAndSinceJavadoc` in `*ArchitectureGuardrailsTests` | ✅ enforced |
| Native `null` returns | Review-only; not mechanically checked | ⚠️ audited debt |
| Signing key isolation & lifecycle | `keys/*Tests`, `keys/TenantJwkWiringIntegrationTests`, `keys/SigningKeyRotationGraceIntegrationTests`, `ui/controller/AdminSigningKeyControllerTests` | ✅ resolved (H3 / #22) |
| Admin role separation | `ui/security/UiSecurityAuthorizationIntegrationTests`, `ui/security/UiSecurityLoginIntegrationTests`, `ui/controller/AdminSigningKeyControllerTests` | ✅ resolved (H1 / #25) |
| DB tenant uniqueness | Tracked in [#21](https://github.com/edmaputra/ed-idp/issues/21) | ⚠️ audited debt |

## Baseline documentation fixes (this pass)

- Flyway → Liquibase across README, docs, architecture, persistence, how-to guides; documented actual changelogs (`db/changelog/iam/db.changelog-iam.json` + `db/changelog/idp/01,02`).
- Spring Boot version aligned to 4.1.2 in `docs/README.md`.
- Module maps updated with the `audit` slice, actual `allowedDependencies`, `ed-idp-account-portal` module, and `ed-idp-e2e` distinction.
- Source/test/resource links updated from `src/...` to `ed-idp-core/src/...` across docs, `ONBOARDING.md`, `CLAUDE.md`, and `.github/instructions`.
- Security filter chain documentation updated to the actual five core chains + UI chain, `@Order(5)` default, MFA-aware form login, `TokensConfig` ownership, and `SCOPE_mfa:write`.
- Roadmap statuses corrected for implemented MFA/audit/self-service/RBAC Admin Console/admin client CRUD; `docs/roadmap/README.md` coverage snapshot updated.
- Stale `.github/instructions/oauth2-controller.instructions.md` rewritten to current packages and classes.
