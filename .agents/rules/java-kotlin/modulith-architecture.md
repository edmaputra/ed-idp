---
description: "Vertical-slice Modulith architecture rules for ed-idp-core."
globs:
  - "ed-idp-core/src/main/java/**/*.java"
---

# Vertical-Slice Modulith Architecture

`ed-idp-core` is a modular monolith organized by business capability, not by technical layer.
Spring Modulith (`@ApplicationModule`) enforces slice boundaries.

## 1. Slice Boundaries 🔴 MUST

- A slice may only import public types from slices listed in its `package-info.java`
  `allowedDependencies`. Everything else is a compile-time Modulith violation.
- Never bypass a slice with raw SQL against another slice's tables; add a public port/service in
  the owning slice.
- `package-info.java` is the only place that declares dependencies. Do not hide a dependency by
  moving code into `shared`.
- Keep `shared` for genuinely cross-cutting, dependency-free endpoints (currently `/logged-out`).

```java
// ❌ BAD: tokens slice importing users internals directly (not in allowedDependencies)
import io.github.edmaputra.edidp.users.UserProfileRepository;

// ✅ GOOD: depend on claims.UserClaimsService or another declared dependency
import io.github.edmaputra.edidp.claims.UserClaimsService;
```

## 2. Thin Adapters, Deep Services 🔴 MUST

- Controllers (`*Controller`) validate/translate HTTP input and delegate to a service; they do
  not contain business rules, transaction logic, or direct persistence.
- Services own use-case orchestration and return immutable result records or domain values.
- External boundaries (persistence, key management, audit sink, token stores) sit behind ports
  (interfaces or small service types) so tests and future adapters (KMS, Redis, external
  schedulers) can replace them.

```java
// ✅ GOOD: controller delegates to a service
@PostMapping("/oauth2/introspect")
public ResponseEntity<Map<String, Object>> introspect(...) {
  IntrospectTokenResult result = introspectTokenService.introspect(command);
  return toResponse(result);
}
```

## 3. Transaction Boundaries 🔴 MUST

- `@Transactional` belongs on the service/use-case method, not on controllers or repositories.
- Read-only queries use `@Transactional(readOnly = true)`.
- Do not call across module boundaries inside a transaction whose rollback semantics depend on
  the other module's internals.

## 4. Configuration & Properties 🟡 SHOULD

- Bind configuration properties with `@ConfigurationProperties` + `@EnableConfigurationProperties`
  (see `TokenPolicyProperties`), not scattered `@Value` fields.
- Configuration records/values validate defaults and normalize inputs (trim/lowercase scopes).
- Slice-local configuration classes (`*Config`) stay inside the slice.

## 5. Verification 🔴 MUST

`ApplicationModules.of(Application.class).verify()` must pass. When adding a new slice:

1. Create `package-info.java` with `@ApplicationModule(allowedDependencies = { ... })`.
2. Update `.agents/rules`/`AGENTS.md`/architecture docs slice table.
3. Add or update tests covering the slice's public behaviour.
