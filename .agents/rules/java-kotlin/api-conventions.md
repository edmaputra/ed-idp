---
description: "HTTP API conventions for ed-idp REST and OAuth endpoints."
globs:
  - "ed-idp-core/src/main/java/**/*Controller.java"
  - "ed-idp-ui/src/main/java/**/*Controller.java"
  - "ed-idp-account-portal/src/main/java/**/*Controller.java"
---

# API Conventions

## 1. URL & Resource Naming 🔴 MUST

- Lowercase kebab-case segments; nouns for resources, verbs only for operations that are not
  CRUD (e.g. `/api/v1/users/me/password`, `/admin/tenants/{tenant}/signing-keys/rotate`).
- Version public REST APIs with `/api/v1/...` (existing self-service resource server).
- Tenant-prefixed variants use `/t/{tenant}/...` and are rewritten by `TenantContextFilter` to
  the canonical path; do not duplicate controller methods for both forms.
- OAuth2/OIDC protocol endpoints keep their RFC paths (`/oauth2/token`, `/oauth2/authorize`,
  `/oauth2/introspect`, `/oauth2/revoke`, `/userinfo`, `/connect/logout`,
  `/.well-known/openid-configuration`, `/oauth2/jwks`).

## 2. HTTP Semantics 🔴 MUST

- Use proper methods and status codes: `200` reads/updates, `201` creations, `204` deletes,
  `400` validation, `401`/`403` auth, `404` missing, `409` conflicts, `429` throttling.
- Never return `200` with an error payload for REST endpoints. OAuth protocol endpoints instead
  follow RFC error JSON (`{ "error": "...", "error_description": "..." }`) with the RFC-specified
  status codes.
- Controllers are thin: parse input, call a service, map the result record; no repository calls
  or business logic (see `modulith-architecture.md`).

## 3. Request/Response Shapes 🔴 MUST

- Request and response types are Java `record`s with validation in compact constructors.
- Scope-protected self-service endpoints (`/api/v1/users/me/**`) require bearer JWT scopes as
  configured in `SecurityConfig` (e.g. `SCOPE_profile`, `SCOPE_profile:write`,
  `SCOPE_password:write`, `SCOPE_mfa:write`, `SCOPE_account:manage`).
- Do not return stack traces, raw exception messages, or sensitive fields in responses.
  Handle `IllegalArgumentException`/`AuthenticationException` with `@ExceptionHandler` or
  explicit status mapping.
- JSON content type on API responses (`application/json`); HTML only for browser UI flows.

## 4. Admin & UI Controllers 🟡 SHOULD

- Admin console controllers (`ed-idp-ui`) authenticate via the Admin Console chain and require
  `ROLE_ADMIN` for mutating operations; use CSRF tokens in forms/HTMX requests.
- HTMX fragments return HTML partials; full-page GETs return templates. Keep fragment validation
  and status mapping consistent.
- State-changing admin operations emit `SecurityAuditEvent` through `AuditEventPort`.

## 5. Documentation 🟡 SHOULD

- When adding or changing an endpoint, update the relevant `docs/features/*.md` and
  `README.md` endpoint tables in the same PR.
- Include example requests/responses in feature docs for new public APIs.
