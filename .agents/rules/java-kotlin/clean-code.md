---
description: "Modern Java 25 clean-code rules for ed-idp."
globs:
  - "**/*.java"
---

# Clean Code & Modern Java

## 1. Records for Value Objects, Commands, Results, Events, DTOs 🔴 MUST

- Use `record` for immutable data carriers: commands (`IntrospectTokenCommand`), results
  (`IntrospectTokenResult`), API DTOs, audit events.
- Validate invariants in a compact constructor and fail fast with `IllegalArgumentException` /
  `Objects.requireNonNull`.
- Normalize inputs in the compact constructor (trim, lowercase, default tenant).
- Mutable JPA entities (e.g. `UserProfile`) may remain classes; never leak them across HTTP or
  module boundaries.

```java
// ✅ GOOD
public record CreateRoleCommand(String name, List<String> permissionIds) {
  public CreateRoleCommand {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("Role name must not be blank");
    }
    permissionIds = permissionIds == null ? List.of() : List.copyOf(permissionIds);
  }
}
```

## 2. Dependency Injection 🔴 MUST

- Constructor injection with `final` fields only. No field injection (`@Autowired` on fields).
- Use `Objects.requireNonNull` for required collaborators.
- Optional collaborators that have a safe no-op (e.g. `AuditEventPort.noop()`) may use an
  overloaded constructor for tests, but the Spring-injected constructor stays explicit.
- Lombok is permitted for boilerplate (`@RequiredArgsConstructor`, `@Getter`, `@Slf4j`,
  `@Builder`) when it does not hide validation or make records mutable.

## 3. Null Safety & Error Handling 🔴 MUST

- Never return `null` for collections or optional values: return `Optional<T>`, `List.of()`,
  `Map.of()`.
- Throw meaningful domain exceptions (`IllegalArgumentException`, typed exceptions) instead of
  returning sentinel values.
- Do not swallow exceptions; if catching, log with context and either rethrow or translate into
  a documented result.
- Never use `System.out` or `printStackTrace()`.

## 4. Mandatory Type-Level Javadoc 🔴 MUST

Every class, interface, record, and enum has Javadoc with:

```java
/**
 * One-line purpose of the type.
 *
 * @author edmaputra
 * @since 0.0.1
 */
```

Add `@param` for record components that are not obvious. Update `@since` for new types to the
current version.

## 5. Method & Naming Discipline 🟡 SHOULD

- Guard clauses first; keep nesting flat; extract private helpers when a method exceeds ~40 lines.
- Names describe domain intent (`ensureActiveKey`, `resolveTenantIssuer`), not mechanics
  (`processData`).
- No wildcard imports; order imports Java → third-party → project.
- Prefer `Optional` / streams only when they stay readable; a simple loop is fine.
- Prefer immutability (`List.copyOf`, unmodifiable maps) for returned collections.

## 6. Testing 🔴 MUST

Every behaviour change ships with unit or slice tests covering success and failure paths; bug
fixes ship with a regression test that fails before the fix. See
[`testing-standards.md`](testing-standards.md).
