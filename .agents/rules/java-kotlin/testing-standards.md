---
description: "Testing tiers and patterns for ed-idp."
globs:
  - "**/src/test/**/*.java"
---

# Testing Standards

## 1. Test Tier Separation 🔴 MUST

| Tier | Location | Runner | Use |
|---|---|---|---|
| Unit / slice | `ed-idp-core`, `ed-idp-ui`, `ed-idp-account-portal` `src/test` `*Test` | Surefire (`./mvnw test`) | Fast tests; no browser |
| Integration / protocol | Same modules, Spring context tests | Surefire | Repository, security chain, token flow tests |
| E2E browser | `ed-idp-e2e` `*E2EIT` | Failsafe (`./mvnw verify`) | Real browser Selenide + protocol E2E |

- Never start a browser or use Selenide from Surefire tests.
- E2E tests use `@SpringBootTest(webEnvironment = RANDOM_PORT)` and resolve URLs via
  `baseUrl()`/`url(path)`; never hard-code ports.

## 2. Page Object Model 🔴 MUST

All browser interactions live in Page Objects under `io.github.edmaputra.edidp.e2e.pages` with
fluent navigation (e.g. `AdminLoginPage`, `AdminClientsPage`, `OAuthConsentPage`). Tests express
intent; they do not contain raw Selenium selectors.

**E2E Test Suites**: see `docs/how-to/07-end-to-end-testing.md` for the current suite list
(admin login, clients, users, PKCE flow, consent flow). Update this list when adding suites.

## 3. Assertions & Isolation 🔴 MUST

- Use JUnit 5 + AssertJ (`assertThat(...)`) and Mockito where appropriate.
- Each test is independent; do not rely on ordering.
- H2 in-memory state can leak between Spring contexts: when overriding datasource properties in
  tests, provide a unique `spring.datasource.url` via `@TestPropertySource`/`@DynamicPropertySource`.
- Use Awaitility or Selenide waits for async UI; no `Thread.sleep`.

## 4. Failure Diagnostics 🔴 MUST

Selenide saves failure screenshots (`.png`) and HTML source (`.html`) in
`ed-idp-e2e/target/selenide-reports/`. A failing CI job must upload these artifacts.

## 5. Coverage 🔴 MUST

- Target at least **80% line coverage** on core business/domain logic.
- Coverage uses the JaCoCo ratchet in the root `pom.xml`; do not lower the configured baseline
  to merge a change.
- Config/bootstrap wiring, generated templates, and E2E plumbing are excluded from the
  business-logic target.

## 6. Commands

```bash
./mvnw test                                         # unit + slice tests
./mvnw -Dtest=ClassName test                        # single test class
./mvnw clean verify                                 # full verification incl. E2E
./mvnw verify -pl ed-idp-e2e                        # E2E only
./mvnw test -pl ed-idp-e2e -Dtest=ClassName -Dsurefire.failIfNoSpecifiedTests=false
```
