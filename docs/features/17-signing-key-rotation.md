# Feature 17 — Per-Tenant Signing Key Lifecycle & Rotation

`ed-idp` signs JWTs with persisted, tenant-scoped RSA signing keys. Each tenant maintains a small
key lifecycle (`NEXT → ACTIVE → RETIRED`) so keys can be rotated without invalidating tokens that
are still within their verification grace period.

## Key lifecycle

| Status | Meaning |
|---|---|
| `NEXT` | Pre-published in the tenant's JWKS for upcoming rotation; not used for signing yet |
| `ACTIVE` | Currently signs the tenant's tokens (set as `kid` on the JWS header) |
| `RETIRED` | Previously active; still published in JWKS for verification until `retired_until` (`now + grace-period`), then pruned |

Operations (`keys/SigningKeyService`, transactional and tenant-scoped):

- `ensureProvisioned(tenantId)` — prunes expired retired keys and ensures exactly one `ACTIVE` and
  one `NEXT` key exist. Lazy, idempotent, and race-safe via the unique `(tenant_id,
  lifecycle_slot)` constraint.
- `rotateNow(tenantId)` — promotes `NEXT` to `ACTIVE` (or generates an active key when absent),
  retires the previous `ACTIVE` for the grace period, and generates a fresh `NEXT`.
- `rotateIfDue(tenantId)` / `rotateAllDue()` — rotate only when `rotation_due_at <= now`; intended
  for an external scheduler. **No `@Scheduled` job runs inside the application**; the stored
  `rotation_due_at` and `retired_until` timestamps are ready for a future scheduler service.
- `pruneExpired(tenantId)` / `pruneExpired()` — delete retired keys whose grace period has elapsed.
- `publishableKeys(tenantId)` — returns decrypted RSA keys for `ACTIVE`, `NEXT`, and unexpired
  `RETIRED`; callers exposing JWKS strip them to public JWK.
- `status(tenantId)` — read-only public-safe summary (does not provision or prune); retired entries
  outside grace are omitted from the summary until pruned.

Startup warm-up provisions `demo` keys before seeding when `edidp.seeding.enabled=true` (the
default development configuration). Tenants are otherwise provisioned lazily on first token
issuance or JWKS access.

## Signing, verification, and JWKS

- `keys/TenantJwkSource` implements Nimbus `JWKSource<SecurityContext>` using the request's
  `TenantContext` (default `demo` when unbound) and exposes only that tenant's publishable keys.
  It is read-only and never mutates keys on verification paths.
- `tokens/TokensConfig.jwtTokenCustomizer` ensures the tenant is provisioned and sets the active
  `kid` on the JWS header, so the encoder selects exactly the active key.
- `oauth/metadata/TenantJwksController` serves `GET /t/{tenant}/oauth2/jwks` for the resolved
  tenant (path/context mismatch is rejected with `400 invalid_request`) and returns public JWK
  fields only. The SAS-provided `GET /oauth2/jwks` uses the default `demo` tenant context.
- Tokens signed by a `RETIRED` key continue to verify while the key is published during grace;
  after `retired_until` + prune, the key disappears from JWKS and no longer verifies.
- `TenantClaimJwtValidator` continues to enforce that the token `tenant_id` matches the resolved
  request tenant.

## Storage & encryption

Liquibase changelog `ed-idp-core/src/main/resources/db/changelog/idp/03-create-signing-keys.yaml`
creates `signing_keys`:

| Column | Notes |
|---|---|
| `kid` | Primary key (UUID) |
| `tenant_id` | Owning tenant; leading column in all queries/indexes |
| `algorithm` | `RS256` |
| `status` | `NEXT`, `ACTIVE`, or `RETIRED` |
| `lifecycle_slot` | `ACTIVE`/`NEXT` for live slots, `kid` for retired rows; unique with `tenant_id` |
| `public_jwk` | Public JWK JSON only (never private fields) |
| `private_jwk_encrypted` | AES-256-GCM payload (`v1:` + Base64(IV || ciphertext)) |
| `created_at`, `activated_at`, `retired_until`, `rotation_due_at` | Lifecycle timestamps (`TIMESTAMP WITH TIME ZONE`) |

Private JWK JSON is encrypted through `keys/PrivateKeyCipher` (`AesGcmPrivateKeyCipher`) with a
256-bit key derived (SHA-256) from `app.signing-keys.encryption-key`. The cipher is a port so a
future KMS/HSM adapter can replace it. Private key material is never logged or returned in API
responses; `SigningKey.toString()` omits encrypted material.

## Admin API

Base path defaults to `/admin` (`edidp.ui.base-path`). Routes require an authenticated session with
`ROLE_ADMIN` (explicit matcher before the broader `/admin/**` rule); CSRF remains enabled.

| Method | Path | Purpose |
|---|---|---|
| `GET` | `{basePath}/tenants/{tenant}/signing-keys` | Public-safe lifecycle status (`SigningKeySummary`) |
| `POST` | `{basePath}/tenants/{tenant}/signing-keys/rotate` | Rotate keys immediately (`SigningKeyRotationResult`) |

`GET` response (`200 application/json`):

```json
{
  "tenantId": "demo",
  "active": { "kid": "...", "algorithm": "RS256", "status": "ACTIVE", "createdAt": "...", "activatedAt": "...", "retiredUntil": null, "rotationDueAt": "..." },
  "next":   { "kid": "...", "algorithm": "RS256", "status": "NEXT",   "createdAt": "...", "activatedAt": null,  "retiredUntil": null, "rotationDueAt": null },
  "retired": []
}
```

An unprovisioned tenant returns `active: null`, `next: null`, `retired: []` (GET is read-only).

`POST .../rotate` response (`200 application/json`):

```json
{
  "tenantId": "demo",
  "active":  { "kid": "<old next or new>", "algorithm": "RS256", "status": "ACTIVE",  "activatedAt": "...", "rotationDueAt": "..." },
  "retired": { "kid": "<previous active>", "algorithm": "RS256", "status": "RETIRED", "retiredUntil": "..." },
  "next":    { "kid": "<fresh next>", "algorithm": "RS256", "status": "NEXT", "createdAt": "..." }
}
```

If the tenant had no active key before rotation (never provisioned), `retired` is `null` and the
endpoint creates an active + next pair without retiring anything. Error responses use
`400 {"error":"invalid_request","error_description":"Invalid tenant identifier"}` for invalid
tenant identifiers.

### Audit events

Both events carry tenant, actor principal (authenticated admin username, or `system` for
scheduler/warm-up paths), and key IDs only — never key material:

- `KEY_PROVISIONED` — emitted when provisioning creates new key material (`activeKid`, `nextKid`,
  `activeCreated`, `nextCreated`).
- `KEY_ROTATED` — emitted after successful rotation (`activeKid`, `retiredKid` when present,
  `nextKid`).

## Configuration (`app.signing-keys.*`)

| Property | Env var | Default | Notes |
|---|---|---|---|
| `app.signing-keys.rotation-interval` | `APP_SIGNING_KEYS_ROTATION_INTERVAL` | `30d` | Due interval for active keys |
| `app.signing-keys.grace-period` | `APP_SIGNING_KEYS_GRACE_PERIOD` | `7d` | Retired key publication/verification window |
| `app.signing-keys.algorithm` | `APP_SIGNING_KEYS_ALGORITHM` | `RS256` | Only `RS256` accepted; startup fails otherwise |
| `app.signing-keys.encryption-key` | `SIGNING_KEYS_ENCRYPTION_KEY` | *(dev-only fallback)* | Must be set in non-development environments |

## Implementation map

| Concern | Class / file |
|---|---|
| Slice package | `ed-idp-core/src/main/java/io/github/edmaputra/edidp/keys/` |
| Lifecycle service | `keys/SigningKeyService`, `keys/SigningKeyRotationResult` |
| Domain/config | `keys/SigningKey`, `keys/SigningKeyStatus`, `keys/SigningKeySummary`, `keys/SigningKeyProperties`, `keys/KeysConfig` |
| Persistence | `keys/SigningKeyRepository`, `keys/JdbcSigningKeyRepository`, `db/changelog/idp/03-create-signing-keys.yaml` |
| Crypto/JWK | `keys/PrivateKeyCipher`, `keys/AesGcmPrivateKeyCipher`, `keys/RsaSigningKeyGenerator`, `keys/TenantJwkSource` |
| Protocol wiring | `oauth/SecurityConfig.jwtDecoder`, `oauth/metadata/TenantJwksController`, `tokens/TokensConfig.jwtTokenCustomizer` |
| Admin API | `ed-idp-ui/.../ui/controller/AdminSigningKeyController`, `ui/security/UiSecurityConfig` |
| Tests | `keys/*Tests`, `keys/TenantJwkWiringIntegrationTests`, `keys/SigningKeyRotationGraceIntegrationTests`, `ui/controller/AdminSigningKeyControllerTests` |

### Out of scope (future work)

KMS/HSM-backed key storage, ES256/EdDSA algorithm agility, emergency key-compromise revocation,
an external scheduler service, and an Admin Console HTML management page.
