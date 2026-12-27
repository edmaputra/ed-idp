---
description: "Logging, MDC context, and security audit standards for ed-idp."
globs:
  - "**/*.java"
---

# Logging & Observability

## 1. SLF4J Parameterized Logging 🔴 MUST

- Use SLF4J (`@Slf4j` from Lombok or `LoggerFactory`), parameterized `{}` placeholders.
- Never use `System.out`, `System.err`, or `printStackTrace()`.
- Log messages state what happened and include identifiers needed to correlate (`tenantId`,
  `clientId`, `username`, `kid`); never log raw tokens, secrets, passwords, authorization
  headers, private keys, or recovery codes.

```java
// ✅ GOOD
log.warn("Client authentication failed for clientId={} tenantId={}", clientId, tenantId);

// ❌ BAD
System.out.println("auth failed: " + authorizationHeader);
```

## 2. Log Levels 🔴 MUST

- `ERROR` — failed request/operation requiring attention; include exception as last argument.
- `WARN` — rejected/denied requests, fallbacks, suspicious input.
- `INFO` — lifecycle events (startup, key rotation, bootstrap seeding), one line each.
- `DEBUG` — diagnostic detail, off by default in production.

## 3. Tenant Context Propagation 🔴 MUST

- Resolve tenant once per request in `TenantContextFilter` using Java 25 `ScopedValue` via
  `TenantContext`.
- Do not store tenant in thread-local `ThreadLocal`; use `TenantContext.callWithTenant` /
  `runWithTenant` when propagating across async boundaries.
- If MDC is populated for logs, set `tenantId` before handling and clear it in a `finally` block
  (or use `MDC.putCloseable`). Never leak request context into pooled threads.

## 4. Structured Security Audit Events 🔴 MUST

- Emit security-relevant actions through `AuditEventPort` / `SecurityAuditEvent`
  (`SecurityAuditAction`, `SecurityAuditStatus`), not ad-hoc log lines.
- `SecurityAuditEvent` redacts sensitive detail keys; still avoid passing secrets.
- Cover at least: login success/failure, token issuance/failure, introspection, revocation,
  consent grant/denial, MFA enrollment/verification/failure, profile/password changes, and
  signing-key rotation.

## 5. Metrics & Health 🟢 MAY

- `spring-boot-starter-actuator` is available in `ed-idp-core`; expose only the endpoints needed
  in production (`health`, `info`).
- When adding metrics, use Micrometer naming `<domain>.<subject>.<unit>` (e.g.
  `edidp.signing_keys.rotations.total`).
