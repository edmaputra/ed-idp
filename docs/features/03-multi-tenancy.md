# Feature 3 — Multi-Tenancy

Every piece of OAuth2 state — registered clients, authorizations, consents, users, and profile attributes — is isolated per tenant. Tenant identity is resolved once per request and propagated through a scoped value context.

> **Resolution model:** the tenant is carried in the request path (`/t/{tenant}/...`) and may also be supplied via `X-Tenant-ID` when header resolution is enabled.

## Tenant resolution

`tenancy/TenantContextFilter` (Spring `OncePerRequestFilter`, **highest precedence**) delegates to `ResolveTenantService`, which resolves the tenant with header precedence over path:

1. **Header** (if `header-enabled`) — `X-Tenant-ID` (or configured `tenant.resolution.header-name`). When `enforce-trusted-proxy-for-header=true`, the header is honored only from `tenant.resolution.header-trusted-sources`.
2. **Path** (if `path-enabled`) — pattern `/t/{tenant}/...`. For machine and self-service endpoints, the path is rewritten (e.g. `/t/{tenant}/oauth2/introspect` → `/oauth2/introspect`) so downstream chains see the canonical path.
3. **Unresolved** — when `require-explicit-tenant=false`, no scoped tenant is bound and services fall back to `demo` via `TenantContext.getCurrentTenantOrDefault("demo")`; when `true`, the filter rejects the request with `400 {"error":"invalid_request"}`.

Tenant IDs must match `^[A-Za-z0-9_-]+$`.

The resolved value is bound via `TenantContext.callWithTenant(tenantId, ...)` or `TenantContext.runWithTenant(tenantId, ...)` during request filter execution.

## TenantContext

Java 25 `ScopedValue` holder:

- `runWithTenant(tenantId, runnable)`
- `callWithTenant(tenantId, callable)`
- `getCurrentTenant()` → `Optional<String>`
- `getCurrentTenantOrDefault(fallback)`

Use cases and services read it directly through `TenantContext`.

## Tenant-aware OAuth2 services

Each extends its Spring JDBC counterpart and filters/stamps `tenant_id` (default `demo`):

| Service | Base class | Behavior |
|---|---|---|
| `TenantAwareRegisteredClientRepository` | `JdbcRegisteredClientRepository` | `save` stamps tenant; `findById`/`findByClientId` filter by tenant |
| `TenantAwareOAuth2AuthorizationService` | `JdbcOAuth2AuthorizationService` | `save`/`findById`/`findByToken` scoped to tenant |
| `TenantAwareOAuth2AuthorizationConsentService` | `JdbcOAuth2AuthorizationConsentService` | `save`/`findById` scoped to tenant |

## Per-tenant issuer

`TenantIssuerService.resolveTenantIssuer(baseIssuer, tenantId)` returns `{baseIssuer}/t/{tenantId}` for a valid tenant, or the bare base issuer when no tenant is supplied. This drives discovery, JWKS, and token `iss` claims.

## Configuration

| Property | Default | Meaning |
|---|---|---|
| `tenant.resolution.header-enabled` | `true` | Allow `X-Tenant-ID` header resolution |
| `tenant.resolution.path-enabled` | `true` | Allow `/t/{tenant}/` path resolution |
| `tenant.resolution.header-name` | `X-Tenant-ID` | Header name used for tenant lookup |
| `tenant.resolution.enforce-trusted-proxy-for-header` | `false` | Only honor the header from trusted sources |
| `tenant.resolution.header-trusted-sources` | loopback addresses | Allowed remote addresses when proxy enforcement is on |
| `tenant.resolution.require-explicit-tenant` | `false` | Reject requests without a resolved tenant |

## Database

Liquibase changelogs under `ed-idp-core/src/main/resources/db/changelog/idp/` define the tenant
discriminators: `oauth2_registered_client`, `oauth2_authorization`, `oauth2_authorization_consent`,
`user_profile_attributes`, and `claim_inclusion_rules` use `tenant_id` (default `demo`) with
tenant-leading indexes/unique constraints; `user_profiles` uses a `tenant` column. See
[Persistence & Schema](11-persistence-schema.md).

## Implementation

| Concern | Class / file |
|---|---|
| Filter registration | `oauth/SecurityConfig.tenantContextFilterRegistration(...)` (`HIGHEST_PRECEDENCE`, URL `/*`) |
| Request filter | [`tenancy/TenantContextFilter`](../../ed-idp-core/src/main/java/io/github/edmaputra/edidp/tenancy/TenantContextFilter.java) |
| Resolution logic | [`tenancy/ResolveTenantService`](../../ed-idp-core/src/main/java/io/github/edmaputra/edidp/tenancy/ResolveTenantService.java) + `TenantResolutionPolicy`, `TenantResolutionResult` |
| Scoped value | [`tenancy/TenantContext`](../../ed-idp-core/src/main/java/io/github/edmaputra/edidp/tenancy/TenantContext.java) |
| Service access | `claims/UserClaimsService` reads `TenantContext` directly |
| Tenant-aware stores | `oauth/TenantAwareRegisteredClientRepository`, `TenantAwareOAuth2AuthorizationService`, `TenantAwareOAuth2AuthorizationConsentService` |
| Issuer | `tenancy/TenantIssuerService` |

Notes from the code:

- The filter computes a `TenantResolutionResult`; for machine endpoints it returns a **rewritten path** and forwards a `HttpServletRequestWrapper` so the canonical `/oauth2/introspect|revoke` matchers fire downstream.
- On `invalidRequest()` (strict mode) it writes `400 {"error":"invalid_request"}` directly and stops the chain.
- `TenantContext.callWithTenant(...)` binds the Java 25 `ScopedValue` for the request and automatically restores the previous binding when the filter returns; the filter clears the MDC `tenantId` key in a `finally` block.

> The `TenantContextFilter` constructor still accepts header-resolution settings (`header-enabled`, `header-name`, …) in addition to path resolution; strict mode still rejects requests that do not resolve a tenant.

## Tenant resolution — sequence

```mermaid
sequenceDiagram
    participant C as Client
    participant F as TenantContextFilter
    participant R as ResolveTenantService
    participant Ctx as TenantContext (ScopedValue)
    participant Chain as Downstream filter chain

    C->>F: HTTP request (/t/{tenant}/...)
    F->>R: resolve(requestUri, header, remoteAddr)
    R-->>F: TenantResolutionResult(tenantId, source, rewrittenPath?)
    alt tenant resolved
        F->>Ctx: setCurrentTenant(tenantId)
    else strict mode + unresolved
        F-->>C: 400 invalid_request
    end
    alt machine endpoint
        F->>Chain: doFilter(rewritten request)
    else normal
        F->>Chain: doFilter(request)
    end
    Chain-->>F: response
    F->>Ctx: clear() (finally)
    F-->>C: response
```

## Related tests

- `ResolveTenantServiceTests`, `TenantContextFilterTests`, `TenantResolutionStrictModeTests`
