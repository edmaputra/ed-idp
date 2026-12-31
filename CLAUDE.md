# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build & Run Commands

```bash
./mvnw clean package          # Build
./mvnw spring-boot:run        # Run (port 9000)
./mvnw test                   # Run unit & slice tests (fast, no browser)
./mvnw -Dtest=ClassName test  # Run single unit test class
./mvnw clean verify           # Full build + unit tests + Selenide E2E tests
./mvnw verify -pl ed-idp-e2e  # Run Selenide E2E browser tests only
```

H2 console available at `http://localhost:9000/h2-console` (JDBC URL: `jdbc:h2:mem:authdb`).

## Architecture

Multi-module Maven layout:
- `ed-idp-core`: Core authorization server, dynamic claims, tenancy, token policy, audit logging, and user self-service REST API.
- `ed-idp-ui`: Admin Console UI (Spring MVC + Thymeleaf + HTMX) with Admin RBAC/client/user management.
- `ed-idp-account-portal`: Standalone OAuth 2.1/OIDC account portal (port 9001) consuming the self-service REST API; no direct DB access.
- `ed-idp-e2e`: Selenide (Selenium 4) browser automation suite.

Within `ed-idp-core`, a **Vertical-Slice Modular Monolith** is enforced by Spring Modulith package annotations (`@ApplicationModule` in `package-info.java`):

| Module | Package | Responsibility | Allowed Dependencies |
|---|---|---|---|
| `tenancy` | `tenancy/` | Tenant resolution, `TenantContext`, dynamic issuer | None |
| `users` | `users/` | User profiles, dynamic attributes, JPA repositories, self-service API | `tenancy`, `audit` |
| `shared` | `shared/` | Cross-cutting endpoints (`/logged-out`) | None |
| `oauth` | `oauth/` | Spring Security chains, OIDC metadata, JWKs, MFA, tenant JDBC repos | `tenancy`, `shared`, `audit`, `keys` |
| `clients` | `clients/` | Client bootstrap, auth, scope checks | None |
| `authorization` | `authorization/` | Scope validation & authorization policies | `clients` |
| `consent` | `consent/` | User consent checks & approval flow | `audit` |
| `claims` | `claims/` | Dynamic claim assembly & inclusion rules | `users`, `tenancy` |
| `tokens` | `tokens/` | Token policy, introspection (RFC 7662), revocation (RFC 7009), active `kid` signing | `authorization`, `clients`, `claims`, `tenancy`, `audit`, `keys` |
| `audit` | `audit/` | Immutable `SecurityAuditEvent` records, `AuditEventPort`, structured audit logging | `tenancy` |
| `keys` | `keys/` | Per-tenant persisted signing keys, encryption, RSA/JWK helpers | `tenancy`, `audit` |

## Key Domain Concepts

- **Multi-tenancy**: Tenant resolved per-request via `TenantContextFilter` (highest precedence filter) → `TenantContext` (Java 25 `ScopedValue`). Resolution order: HTTP header (`X-Tenant-ID`) → path prefix (`/t/{tenant}/`). Controlled by `tenant.resolution.*` properties. Dynamic issuer resolved by `TenantIssuerService`.
- **Token policy**: Configurable via `app.token.*` (access TTL, refresh TTL, rotation, client credentials allowed scopes). Properties class: `TokenPolicyProperties`.
- **Dynamic claims**: `UserClaimsService` assembles OIDC claims from `UserProfile` + `UserProfileAttribute` + `ClaimInclusionRule`. Claims route to `USERINFO`, `ID_TOKEN`, or `ACCESS_TOKEN` per `ClaimTarget`, guarded against reserved JWT claims.
- **Tenant-aware OAuth2 services**: `TenantAwareOAuth2AuthorizationService`, `TenantAwareOAuth2AuthorizationConsentService`, `TenantAwareRegisteredClientRepository` scope all OAuth2 state per tenant.

## Endpoints

| Endpoint | Purpose |
|---|---|
| `POST /oauth2/token` | Token issuance (all grant types) |
| `POST /oauth2/introspect` | RFC 7662 token introspection |
| `POST /oauth2/revoke` | RFC 7009 token revocation |
| `GET /oauth2/jwks` | Per-tenant JWK Set (`/t/{tenant}/oauth2/jwks`) |
| `GET /.well-known/openid-configuration` | Per-tenant OIDC discovery (`/t/{tenant}/.well-known/openid-configuration`) |
| `GET /userinfo` | OIDC UserInfo |
| `GET /connect/logout` | RP-initiated logout |
| `GET /oauth2/authorize` | Authorization Code / PKCE |
| `GET/PUT /api/v1/users/me` | Self-service profile resource server (JWT scopes) |
| `POST /api/v1/users/me/password` | Self-service password change |
| `GET/POST /api/v1/users/me/mfa/**` | Self-service MFA status/setup/activate/disable |
| `/admin/**` | Admin Console: management routes (clients, users, RBAC, tenants, signing keys, `/api/**`) require `ROLE_ADMIN`; dashboard landing and `/profile/**` allow `ROLE_ADMIN`/`ROLE_USER` web sessions |
| port `9001` | Standalone account portal consuming `/api/v1/users/me/**` |

## Testing Patterns

- Integration tests extend `AuthServerIntegrationTests` (provides `TestRestTemplate`, OAuth flow helpers, CSRF extraction).
- Unit tests use Mockito + AssertJ.
- E2E browser tests in `ed-idp-e2e` use Selenide (Selenium 4) + JUnit 5 + Maven Failsafe:
  - Base class: `BaseE2ETest` boots `UiApplication` on `RANDOM_PORT`.
  - Page Object Models: `AdminLoginPage`, `AdminDashboardPage`, `AdminClientsPage`, `AdminUsersPage`, `OAuthConsentPage`.
  - Failure artifacts: screenshots (`.png`) and HTML source (`.html`) are saved to `ed-idp-e2e/target/selenide-reports/`.
- H2 state leaks between Spring contexts — use a unique `spring.datasource.url` in `@TestPropertySource` when overriding properties.
- Unauthenticated `/oauth2/token` falls through to the login page rather than returning `invalid_client`; pass invalid credentials explicitly to force the error response.
- Custom introspection/revocation endpoints require the auth/consent services to be registered explicitly in `SecurityConfig`.

## Built-in Test Credentials

| Type | Client ID / User | Secret/Method |
|---|---|---|
| Confidential | `demo-client` | `demo-secret` (basic auth) |
| Public (PKCE) | `pkce-public-client` | none |
| User | `demo-user@example.com` (or `demo-user`) | `demo-password` |
| Admin | `admin@example.com` (or `admin`) | `admin-password` |

## Database

Liquibase manages the schema: `ed-idp-core/src/main/resources/db/changelog/db.changelog-master.yaml` includes the
`ed-iam-management` changelog (`db/changelog/iam/db.changelog-iam.json`) plus project changelogs under
`db/changelog/idp/` (`01-create-oauth2-tables.yaml`, `02-create-user-profiles-and-claims-tables.yaml`).
Default: H2 in-memory. Switch to a real DB by overriding `spring.datasource.*` properties.
