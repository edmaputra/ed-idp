---
description: "Security configuration and secret handling standards for ed-idp."
globs:
  - "**/*.java"
  - "**/*.properties"
---

# Security Standards

## 1. Defensive Filter-Chain Ordering 🔴 MUST

- `TenantContextFilter` is registered at `Ordered.HIGHEST_PRECEDENCE` for `/*`, before Spring
  Security chains, so every chain sees the resolved tenant.
- Chains in `ed-idp-core` (`oauth/SecurityConfig`) stay ordered and mutually exclusive:
  1. `@Order(1)` tenant machine endpoints (`/t/{tenant}/oauth2/introspect|revoke`) — `permitAll`,
     credentials validated inside the controller with RFC-compliant JSON errors.
  2. `@Order(2)` authorization server endpoints + `/oauth2/authorize-consent`.
  3. `@Order(3)` user self-service resource server (`/api/v1/users/me/**`) — JWT +
     `TenantClaimJwtValidator`, scope-gated per method.
  4. `@Order(4)` canonical `/oauth2/introspect`, `/oauth2/revoke` — controller-auth.
  5. `@Order(5)` default chain — form login; public only for `/logged-out`, tenant discovery and
     tenant JWKS, `/login/mfa-challenge`.
- `ed-idp-ui` owns only its Admin Console chain (`UiSecurityConfig`) for `/admin/**`,
  `/ui-assets/**`, `/login`, `/`.
- Any new chain must declare a unique `@Order`, a tight `securityMatcher`, and explicit
  authorization. Deny by default; do not add `permitAll()` without a reason in the PR.
- Admin-only operations (client management, user directory, RBAC, signing-key rotation) require
  `ROLE_ADMIN` via an explicit matcher placed before the general `/admin/**` rule; `ROLE_USER`
  must not reach them.

## 2. Authentication & Credentials 🔴 MUST

- Passwords are BCrypt-encoded (`BCryptPasswordEncoder`); never log, return, or store plaintext.
- OAuth2 client secrets remain BCrypt-encoded in JDBC state; ROPC/plaintext comparisons are
  forbidden.
- MFA challenges must not be bypassable by direct navigation to protected routes; respect the
  `MFA_VERIFIED` authority semantics used by `MfaAuthenticationSuccessHandler`.
- Session cookies use `EDIDP_SESSIONID`; do not weaken cookie flags or CSRF on state-changing
  browser endpoints.

## 3. CSRF & Browser Security 🔴 MUST

- CSRF is disabled only on stateless/machine endpoints with explicit justification (token,
  introspect, revoke, self-service resource server, admin REST if token-based).
- Interactive UI and admin form endpoints keep CSRF enabled; use the CSRF token in HTMX/forms.
- Keep `X-Frame-Options` / CSP defaults unless a documented embedding need exists.

## 4. Secrets & Configuration 🔴 MUST

- No secrets in source control. Development defaults in `application.properties` must use
  `${ENV_VAR:default}` form and be documented as dev-only.
- Encrypt sensitive material at rest (e.g. MFA TOTP secrets via `iam.jwt.secret`, signing-key
  private JWKs via a dedicated encryption key); never expose private keys or secrets in logs,
  responses, or JWKS (public JWK only).
- Production guidance keeps `tenant.resolution.enforce-trusted-proxy-for-header=true` and strips
  externally supplied tenant headers at the edge.

## 5. Input & Token Validation 🔴 MUST

- Validate path/header tenant identifiers, redirect URIs, scopes, and PKCE parameters; public
  clients require PKCE `S256`.
- Use parameterized SQL/`JdbcTemplate` placeholders; never concatenate untrusted values into SQL
  or SpEL.
- Validate JWT `iss`, `tenant_id`, signature, and expiry on resource-server endpoints.
- Apply OAuth error codes (`invalid_client`, `invalid_request`, `invalid_scope`, `invalid_grant`,
  `unsupported_grant_type`, `unauthorized_client`) consistently.

## 6. Audit & Rate Limiting 🟡 SHOULD

- Every auth failure, scope denial, and admin security operation emits an audit event (see
  `logging-and-observability.md`).
- New externally exposed endpoints should be considered for rate limiting and abuse protection;
  document thresholds as configuration properties.
