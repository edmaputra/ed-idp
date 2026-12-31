# Spec 001 — Automated Per-Tenant Signing Key Rotation

- **Status:** Implemented (2026-12-30)
- **Date:** 2026-12-27
- **Roadmap item:** Phase 1 — Automated Cryptographic Key Rotation ([docs/features-and-roadmap.md](../features-and-roadmap.md))
- **Supersedes debt:** conformance audit finding H3 ([issue #22](https://github.com/edmaputra/ed-idp/issues/22))

## 1. Problem

`oauth/SecurityConfig.jwkSource()` generates a single RSA keypair at startup into an
`ImmutableJWKSet`. `TenantJwksController` ignores the `{tenant}` path variable, serves that same
key set for every tenant, and keys are lost on restart. There is no rotation lifecycle, no
key material persistence, and no per-tenant isolation of signing material.

## 2. Goal

Introduce durable, per-tenant RSA signing keys with a `NEXT → ACTIVE → RETIRED` lifecycle,
tenant-scoped JWKS publication, key selection with `kid` headers, and admin-only status/rotate
endpoints. Rotation is invoked programmatically (startup provision + admin rotate; future
external scheduler entry points) — **no in-process `@Scheduled` job** is introduced.

## 3. Decisions already settled

| Decision | Value |
|---|---|
| Scope | Per-tenant keys; every row and query scoped by `tenant_id` |
| Lifecycle | `NEXT` (published, not signing) → `ACTIVE` (signs, sets `kid`) → `RETIRED` (published for verification until `retired_until`) → pruned |
| Properties | `app.signing-keys.rotation-interval=30d`, `app.signing-keys.grace-period=7d`, `app.signing-keys.algorithm=RS256`, `app.signing-keys.encryption-key` (dedicated, dev fallback) |
| Storage | Liquibase table `signing_keys`; private JWK encrypted at rest (AES-256-GCM); public JWK stored unstripped only for public fields; abstraction behind repository + cipher port for future KMS/HSM |
| Provisioning | Lazy, race-safe ensure-on-demand per tenant; one `ACTIVE` and one `NEXT` per tenant enforced by DB uniqueness; `demo` warmed at startup |
| Trigger | No `@Scheduled`. Admin endpoint `POST .../rotate` plus service methods (`rotateIfDue`, `rotateAllDue`) with stored `rotation_due_at` timestamps for a future external scheduler |
| Admin API | `GET /admin/tenants/{tenant}/signing-keys`, `POST /admin/tenants/{tenant}/signing-keys/rotate`; admin-only (`ROLE_ADMIN`) matcher before the broad `/admin/**` rule; CSRF enabled; audit event `KEY_ROTATED` |
| Out of scope | KMS/HSM, ES256/EdDSA (algorithm validated to `RS256` only), emergency key-compromise revocation flow, distributed scheduler locking beyond DB uniqueness, scheduler service, Admin Console HTML page (JSON endpoints only) |

## 4. Architecture

### 4.1 New slice: `io.github.edmaputra.edidp.keys`

A new Spring Modulith slice in `ed-idp-core` owns signing-key lifecycle and key material:

```text
ed-idp-core/src/main/java/io/github/edmaputra/edidp/keys/
├── package-info.java                 # @ApplicationModule(allowedDependencies = { "tenancy", "audit" })
├── KeysConfig.java                   # @ConfigurationProperties, cipher bean, JWKSource bean, startup warm-up
├── SigningKeyProperties.java         # app.signing-keys.* record with compact-constructor validation
├── SigningKeyStatus.java             # enum NEXT, ACTIVE, RETIRED
├── SigningKey.java                   # record/domain value (kid, tenantId, algorithm, status, timestamps)
├── SigningKeyRepository.java         # port: find/insert/update/delete/list by tenant
├── JdbcSigningKeyRepository.java     # JdbcTemplate adapter for signing_keys
├── PrivateKeyCipher.java             # port: encrypt/decrypt private JWK material
├── AesGcmPrivateKeyCipher.java       # AES-256-GCM adapter keyed from app.signing-keys.encryption-key
├── SigningKeyService.java            # lifecycle: ensure, rotateNow, rotateIfDue, rotateAllDue, pruneExpired, publishable keys, status
├── TenantJwkSource.java              # JWKSource<SecurityContext> implementation backed by SigningKeyService + TenantContext
└── SigningKeySummary.java            # immutable admin/status DTO (public data only)
```

Dependency edges:

- `keys` → `tenancy`, `audit`
- `oauth` → add `keys` (`SecurityConfig` uses the `keys`-provided `JWKSource`; `TenantJwksController` relies on it)
- `tokens` → add `keys` (`TokensConfig.jwtTokenCustomizer` sets the active `kid` on `JwsHeader`)
- `ed-idp-ui` imports the public `keys` API through the core Maven dependency (no new slice in UI)

Update `package-info.java` files in the same PR as the imports; `ApplicationModules.verify()`
must stay green.

### 4.2 Key selection and verification flows

`TenantJwkSource` implements `JWKSource<SecurityContext>`:

- Resolve tenant via `TenantContext.getCurrentTenantOrDefault("demo")` (request filter already
  binds it from path/header; non-request callers must pass a tenant explicitly to service
  methods).
- Compute publishable keys for the tenant: `ACTIVE`, `NEXT`, and `RETIRED` rows whose
  `retired_until > now` (lazily prune expired rows in mutating service methods).
- Return full JWK objects (public + private) to callers that need them; `TenantJwksController`
  and admin status MUST strip to public JWK (`JWK.toPublicJWK()`) and never expose private
  fields.

Signing:

- `TokensConfig.jwtTokenCustomizer` resolves the tenant's active `kid` via `SigningKeyService`
  and sets it on the JWS header (`context.getJwsHeader().keyId(kid)`), so `NimbusJwtEncoder`
  selects exactly the `ACTIVE` key from `TenantJwkSource` instead of failing on multiple
  publication keys.
- `SecurityConfig` removes its private `jwkSource()`/`generateRsaKey()` methods and consumes the
  `JWKSource` bean defined by `keys`.

Verification:

- `NimbusJwtDecoder.withJwkSource(jwkSource)` keeps working: the filter binds the request
  tenant, `TenantJwkSource` returns that tenant's publishable keys, and Nimbus selects by the
  token's `kid`. Tokens signed by a `RETIRED` key verify until `retired_until`; expired/pruned
  keys no longer verify.
- `TenantClaimJwtValidator` remains unchanged (token `tenant_id` must match request tenant).

JWKS endpoints:

- `GET /t/{tenant}/oauth2/jwks` returns only that tenant's public keys (`ACTIVE`, `NEXT`,
  `RETIRED` in grace).
- SAS-provided `GET /oauth2/jwks` (no tenant path) resolves to the default `demo` tenant via
  `TenantContext` fallback, preserving existing metadata/tests.

### 4.3 Provisioning and rotation lifecycle

`SigningKeyService` (all tenant-scoped, transactional):

| Operation | Behaviour |
|---|---|
| `ensureProvisioned(tenantId)` | If tenant has no `ACTIVE`, generate RSA-2048 (`RS256`, random UUID `kid`), insert `ACTIVE` with `activated_at=now`, `rotation_due_at=now+rotation-interval`; ensure `NEXT` exists (generate if absent). Idempotent and race-safe. |
| `rotateNow(tenantId)` | Prune expired retired keys; ensure provisioned; inside one transaction: `NEXT` → `ACTIVE` (or generate new `ACTIVE` if no `NEXT`), previous `ACTIVE` → `RETIRED` with `retired_until=now+grace-period`; generate fresh `NEXT`; set new `ACTIVE.activated_at=now`, `rotation_due_at=now+rotation-interval`; emit audit event `KEY_ROTATED` with old/new active kid and retired kid, no key material. |
| `rotateIfDue(tenantId)` | Calls `rotateNow` only when active `rotation_due_at <= now`; returns whether rotated. |
| `rotateAllDue()` | Finds tenants with due active keys and rotates each (future external scheduler entry point; no `@Scheduled`). |
| `pruneExpired()` | Deletes `RETIRED` rows with `retired_until <= now` (called from `rotateNow`/`ensureProvisioned` and available to scheduler). |
| `publishableKeys(tenantId)` | Public key material for `ACTIVE`, `NEXT`, unexpired `RETIRED` (used by JWK source / JWKS). |
| `status(tenantId)` | `SigningKeySummary` with `tenantId`, active/next metadata (`kid`, `algorithm`, `createdAt`, `activatedAt`, `rotationDueAt`, `retiredUntil`), retired list. |

Race safety for concurrent requests / multiple instances:

- Enforce "one ACTIVE + one NEXT per tenant" with a portable DB uniqueness strategy — e.g., a
  `lifecycle_slot` column set to `ACTIVE`/`NEXT` for live keys and to the unique `kid` for
  `RETIRED` rows, with `UNIQUE (tenant_id, lifecycle_slot)`. Partial unique indexes are not
  portable across H2 and PostgreSQL.
- Catch duplicate-key violations on concurrent provision/rotate and re-read the winner's state
  (no silent overwrite).

Startup warm-up: an `ApplicationRunner` in `KeysConfig` with order before seeding runs
`ensureProvisioned("demo")` via explicit tenant argument (or `TenantContext.runWithTenant`).

### 4.4 Data model & migration

New Liquibase changelog `ed-idp-core/src/main/resources/db/changelog/idp/03-create-signing-keys.yaml`,
included from `db.changelog-master.yaml` after `02-create-user-profiles-and-claims-tables.yaml`
(changeSet id `2026122701-create-signing-keys`, author `edmaputra`):

| Column | Type | Notes |
|---|---|---|
| `kid` | `VARCHAR(64)` | PRIMARY KEY |
| `tenant_id` | `VARCHAR(100)` | NOT NULL; leading column in all queries |
| `algorithm` | `VARCHAR(16)` | NOT NULL (`RS256`) |
| `status` | `VARCHAR(16)` | NOT NULL (`NEXT`/`ACTIVE`/`RETIRED`) |
| `lifecycle_slot` | `VARCHAR(64)` | NOT NULL; unique with `tenant_id` (see race safety) |
| `public_jwk` | `TEXT`/`CLOB` | NOT NULL; public JWK JSON (no private fields) |
| `private_jwk_encrypted` | `TEXT`/`CLOB` | NOT NULL; `v1:<base64(iv \|\| ciphertext)>` |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | NOT NULL, default current timestamp |
| `activated_at` | `TIMESTAMP WITH TIME ZONE` | nullable |
| `retired_until` | `TIMESTAMP WITH TIME ZONE` | nullable, set on retirement |
| `rotation_due_at` | `TIMESTAMP WITH TIME ZONE` | nullable; set on activation |

Indexes/constraints: `ux_signing_keys_tenant_slot (tenant_id, lifecycle_slot)`,
`ix_signing_keys_tenant_status (tenant_id, status)`.

Encryption: `AesGcmPrivateKeyCipher` derives a 256-bit AES key from
`app.signing-keys.encryption-key` (SHA-256 of the configured secret), uses `AES/GCM/NoPadding`
with a fresh random 12-byte IV per write, and stores `v1:` + Base64(IV || ciphertext). Wrong
key or tamper must fail decryption with a typed exception; plaintext private material is never
logged, returned by APIs, or written to the DB.

### 4.5 Admin API (`ed-idp-ui`)

`AdminSigningKeyController` in `ed-idp-ui` (path uses `${edidp.ui.base-path}` via `UiProperties`):

- `GET  {basePath}/tenants/{tenant}/signing-keys` → 200 JSON `SigningKeySummary` (public data
  only). Invalid tenant id → 400. Never returns private JWK material.
- `POST {basePath}/tenants/{tenant}/signing-keys/rotate` → 200 JSON:
  `{ tenantId, active: { kid, algorithm, activatedAt, rotationDueAt }, retired: { kid, retiredUntil }, next: { kid } }`.
  Calls `SigningKeyService.rotateNow(tenant)` and emits `KEY_ROTATED` audit event.

Security (`UiSecurityConfig`):

- Add explicit `.requestMatchers(AntPath/PathPattern for {basePath}/tenants/*/signing-keys,
  {basePath}/tenants/*/signing-keys/**).hasRole("ADMIN")` **before** the general
  `{basePath}/**` matcher.
- CSRF stays enabled; tests send CSRF tokens for POST.
- This also addresses conformance finding H1 for these routes; the broader `/admin/**`
  `ROLE_USER` issue was later resolved in [#25](https://github.com/edmaputra/ed-idp/issues/25).

Audit: add `KEY_ROTATED` to `SecurityAuditAction`; emit through `AuditEventPort` with tenant,
actor principal, old active kid, new active kid, retired kid, and status. No key material in
details.

### 4.6 Configuration

`SigningKeyProperties` (`@ConfigurationProperties("app.signing-keys")`, record with validation):

| Property | Env var | Default | Validation |
|---|---|---|---|
| `app.signing-keys.rotation-interval` | `APP_SIGNING_KEYS_ROTATION_INTERVAL` | `30d` | > 0 |
| `app.signing-keys.grace-period` | `APP_SIGNING_KEYS_GRACE_PERIOD` | `7d` | > 0 |
| `app.signing-keys.algorithm` | `APP_SIGNING_KEYS_ALGORITHM` | `RS256` | only `RS256` accepted; startup fails clearly otherwise |
| `app.signing-keys.encryption-key` | `SIGNING_KEYS_ENCRYPTION_KEY` | dev-only fallback (documented as insecure for prod) | non-blank |

Add properties to `ed-idp-core/src/main/resources/application.properties` and document them in
`docs/features/12-configuration.md`.

## 5. Acceptance criteria

1. `GET /t/{tenantA}/oauth2/jwks` returns only tenant A's public keys; tenant B's keys are
   disjoint; private JWK fields never appear in any response/log.
2. First access/provisioning creates one `ACTIVE` + one `NEXT` key per tenant; repeated or
   concurrent provisioning does not create duplicates.
3. Access/ID tokens are signed with the tenant's `ACTIVE` key and carry its `kid` in the JWS
   header; two tenants' tokens have different `kid`s.
4. `rotateNow` promotes `NEXT` to `ACTIVE` (or creates one), retires the previous `ACTIVE`
   with `retired_until = now + grace-period`, creates a fresh `NEXT`, and updates
   `rotation_due_at`.
5. Tokens signed before rotation still verify (resource server / `JwtDecoder`) while the old
   key is `RETIRED` within grace; new tokens use the new `kid`; after grace expiry + prune the
   old key is gone from JWKS and no longer verifies.
6. `rotateIfDue`/`rotateAllDue` only rotate keys whose `rotation_due_at <= now`; no `@Scheduled`
   annotation or background thread is added.
7. Admin GET/POST endpoints return the specified JSON; `ROLE_USER` receives 403, `ROLE_ADMIN`
   succeeds; POST requires CSRF; rotation emits a `KEY_ROTATED` audit event with no key material.
8. Wrong encryption key or tampered ciphertext cannot be decrypted; stored private material is
   not plaintext at rest.
9. Liquibase migration applies cleanly on H2 (`./mvnw test`) and uses portable constructs;
   existing tests remain green; new tests cover lifecycle, encryption, tenant isolation, JWKS,
   admin authorization, and the pre/post-rotation verification scenario.
10. Documentation updated: new `docs/features/17-signing-key-rotation.md`, `docs/README.md`
    feature index, `docs/features/12-configuration.md`, architecture/roadmap checkbox for key
    rotation, and conformance audit H3 resolved.

## 6. Risks & notes

- H2 vs PostgreSQL type differences for `TEXT`/`CLOB` and timestamps: use Liquibase `CLOB`/types
  compatible with both and test on H2 (existing CI).
- Key generation at first request adds latency; startup warm-up seeds `demo` and lazy provisioning
  only happens once per tenant.
- The default tenant fallback remains `demo` when `TenantContext` is unbound, matching current
  service behaviour; tenant-scoped methods take explicit `tenantId`.
- Rotation is not scheduled in-process by design; until an external scheduler calls
  `rotateIfDue`/`rotateAllDue` or the admin rotate endpoint, keys stay active past
  `rotation_due_at` (visible in status output).
