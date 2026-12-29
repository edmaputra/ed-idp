---
description: "Multi-tenancy isolation and audit rules for ed-idp."
globs:
  - "**/*.java"
  - "**/db/changelog/**"
---

# Multi-Tenancy & Audit

## 1. Tenant Resolution 🔴 MUST

- Resolution order: trusted `X-Tenant-ID` header (when enabled/trusted) then `/t/{tenant}/...`
  path prefix, implemented in `ResolveTenantService`; validated against
  `^[A-Za-z0-9_-]+$`.
- The internal canonical path is rewritten by `TenantContextFilter`; controllers/services see
  canonical paths, while the resolved tenant lives in `TenantContext`.
- When `tenant.resolution.require-explicit-tenant=true`, unresolved requests are rejected with
  `invalid_request`; do not silently default to `"demo"` on request paths.
- Trusted-proxy enforcement must stay configurable and documented: when enabled, header-resolved
  tenant is accepted only from `tenant.resolution.header-trusted-sources`.

## 2. Tenant Context (`ScopedValue`) 🔴 MUST

- `TenantContext.CURRENT_TENANT` is a Java 25 `ScopedValue`; access via
  `getCurrentTenant()` / `getCurrentTenantOrDefault(...)` and bind via `callWithTenant` /
  `runWithTenant`.
- Do not introduce `ThreadLocal` tenant holders. Code must not assume the scoped value survives
  past the filter's handler; propagate explicitly for background/async work.
- Every request-scoped filter that binds context must restore state on completion (ScopedValue
  does this automatically; `TenantContextFilter` must not leak rewrites across requests).

## 3. Persistence Scoping 🔴 MUST

- Every query and write against tenant-owned data filters or stamps `tenant_id` (or `tenant` on
  `user_profiles`, matching the schema) from `TenantContext`.
- **Explicit scheduler discovery exception**: system maintenance queries that must discover which
  tenants have work may span tenants only when they (a) are named as discovery queries on a port,
  (b) return tenant identifiers only — never tenant data or key material, and (c) are followed by
  tenant-scoped operations for every read/write (e.g. `findTenantIdsWithDueActiveKeys`,
  `findTenantIdsWithExpiredRetiredKeys`). Any other cross-tenant query is a violation.
- New tables that hold tenant data include a `tenant_id` column (VARCHAR), a NOT NULL constraint,
  and composite indexes leading with `tenant_id`.
- Default `"demo"` is only for local bootstrapping/dev; reject cross-tenant lookups.
- Tenant-aware OAuth2 stores (`TenantAwareRegisteredClientRepository`,
  `TenantAwareOAuth2AuthorizationService`, `TenantAwareOAuth2AuthorizationConsentService`)
  remain the only way to read/write Spring Authorization Server state.
- JWTs must carry `tenant_id`, and `TenantClaimJwtValidator` must reject bearer tokens whose
  tenant claim does not match the resolved request tenant. Signing keys are tenant-scoped; key
  material from one tenant must never sign or verify another tenant's tokens.

## 4. Dynamic Issuer 🔴 MUST

- Per-tenant issuer URLs are `{app.issuer-uri}/t/{tenant}` via `TenantIssuerService`; use it for
  discovery metadata, JWKS URIs, and token `iss` claims instead of concatenating strings.

## 5. Audit 🔴 MUST

- Security-relevant mutations and auth decisions emit `SecurityAuditEvent` through
  `AuditEventPort`; include tenant, principal, client id (if any), action, and status.
- Audit detail keys containing `password`, `secret`, `credential`, `token`, or `rawToken`
  must stay redacted by `SecurityAuditEvent`; never add unredacted sensitive copies elsewhere.
- Tests for tenant-scoped features must include a cross-tenant isolation assertion (tenant A
  cannot read/write tenant B data or keys).
