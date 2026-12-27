# Feature 11 — Persistence & Schema

State is persisted via Spring Data JPA, Spring JDBC, and Spring Security's JDBC OAuth2 stores. Schema is managed by **Liquibase**, not Flyway, via `ed-idp-core/src/main/resources/db/changelog/db.changelog-master.yaml`. Default database is in-memory H2; any JDBC database can be substituted by overriding `spring.datasource.*` and driver settings.

## Liquibase change logs

| Change log | Origin | Summary |
|---|---|---|
| `db/changelog/iam/db.changelog-iam.json` | `ed-iam-management` dependency (`pom.xml` → `ed-iam.version`, currently `0.13.0`) | IAM tables: `iam_user`, `iam_user_identity`, `iam_group`, `iam_user_group_membership`, `iam_role`, `iam_role_permission`, `iam_scope_node`, `iam_user_role_assignment`, `iam_group_role_assignment`, `iam_user_mfa`, `iam_magic_link_token`, `iam_password_policy`, `iam_allowed_redirect_uri`, `iam_permission` |
| `db/changelog/idp/01-create-oauth2-tables.yaml` | Project (`changeSet` `2026101201-create-oauth2-authorization-server-tables`) | `oauth2_registered_client`, `oauth2_authorization`, `oauth2_authorization_consent` with `tenant_id`, tenant indexes, and `ux_oauth2_registered_client_tenant_client` |
| `db/changelog/idp/02-create-user-profiles-and-claims-tables.yaml` | Project (`changeSet` `2026101202-create-user-profiles-and-claims-tables`) | `user_profiles`, `user_profile_attributes`, `claim_inclusion_rules` with tenant columns/indexes |

`spring.liquibase.change-log=classpath:db/changelog/db.changelog-master.yaml` is configured in
`ed-idp-core/src/main/resources/application.properties`; `ed-iam.liquibase.enabled=false` disables
the starter's duplicate auto-configuration while its changelog is included above.

## Application tables

| Table | Feature model | Key | Notes |
|---|---|---|---|
| `user_profiles` | `users/UserProfile` | `username` | Tenant discriminator column is `tenant` (not `tenant_id`) |
| `user_profile_attributes` | `users/UserProfileAttribute` | `id`; FK `username` → `user_profiles(username)`; unique `ux_user_profile_attribute_key (username, attribute_key)` | Has `tenant_id` (default `demo`) and index `ix_user_profile_attributes_tenant` |
| `claim_inclusion_rules` | `claims/ClaimInclusionRule` | `attribute_key` | Has `tenant_id` (default `demo`), index `ix_claim_inclusion_rules_tenant`, and CSV `targets` column |

> The unique constraint on `user_profile_attributes` currently omits `tenant_id`; the tenant-scoping
> implication is tracked in [`docs/standards/conformance-audit.md`](../standards/conformance-audit.md).

## Spring-managed & IAM tables

`oauth2_registered_client`, `oauth2_authorization`, and `oauth2_authorization_consent` are managed by
the tenant-aware JDBC stores (`oauth/TenantAware*`) and carry a `tenant_id` column with tenant-leading
indexes. `oauth2_registered_client` has a unique `(tenant_id, client_id)` constraint.

User authentication, roles/permissions/groups, MFA enrollments, password policy, and redirect URI
allowlists live in the `iam_*` tables created by the `ed-iam-management` changelog.

## Repositories

| Repository | Notable finders |
|---|---|
| `users/UserProfileRepository` | `findByUsername`, `findByTenantAndUsername` |
| `users/UserProfileAttributeRepository` | `findByTenantIdAndUserProfileUsername`, `existsByTenantIdAndUserProfileUsernameAndAttributeKey` |
| `claims/ClaimInclusionRuleRepository` | `findByTenantIdAndAttributeKeyIn`, `findByTenantIdAndAttributeKey` |

## Switching databases

Override the datasource (example PostgreSQL):

```properties
spring.datasource.url=jdbc:postgresql://localhost:5432/ed_idp
spring.datasource.username=ed_idp
spring.datasource.password=secret
spring.datasource.driver-class-name=org.postgresql.Driver
```

> Integration-test note: H2 state can leak between Spring contexts. When overriding properties in a test, give it a unique `spring.datasource.url` in `@TestPropertySource`.

## Implementation

| Concern | Class / file |
|---|---|
| Change log master | `ed-idp-core/src/main/resources/db/changelog/db.changelog-master.yaml` |
| Project change logs | `ed-idp-core/src/main/resources/db/changelog/idp/01-create-oauth2-tables.yaml`, `02-create-user-profiles-and-claims-tables.yaml` |
| Feature models | `users/UserProfile`, `users/UserProfileAttribute`, `claims/ClaimInclusionRule`, `claims/ClaimTarget` |
| Feature repositories | `users/UserProfileRepository`, `users/UserProfileAttributeRepository`, `claims/ClaimInclusionRuleRepository` |
| OAuth2 JDBC stores | `oauth/TenantAware*` (extend Spring's `Jdbc*` stores) |
| Datasource/Liquibase config | `ed-idp-core/src/main/resources/application.properties` |

Notes from the code:

- The application data tables (`user_profiles`, `user_profile_attributes`, `claim_inclusion_rules`) are managed by **JPA**; the OAuth2 protocol tables are managed by Spring Security's **JDBC** stores (tenant-aware subclasses).
- `ClaimInclusionRule.targets` is a single comma-separated column; `addTarget`/`includesTarget` maintain it.
- `UserProfile` ↔ `UserProfileAttribute` is a `@OneToMany` (cascade delete, lazy).

## Entity relationships

```mermaid
erDiagram
    USER_PROFILES ||--o{ USER_PROFILE_ATTRIBUTES : has
    USER_PROFILE_ATTRIBUTES }o..|| CLAIM_INCLUSION_RULES : "keyed by attribute_key"

    USER_PROFILES {
        string username PK
        string full_name
        string email
        boolean email_verified
        string locale
        string zoneinfo
        string department
        string tenant
        bigint updated_at
    }
    USER_PROFILE_ATTRIBUTES {
        long id PK
        string username FK
        string tenant_id
        string attribute_key
        string attribute_value
    }
    CLAIM_INCLUSION_RULES {
        string attribute_key PK
        string tenant_id
        string targets
    }
```

> The link between attributes and rules is **by `attribute_key` (within a tenant)**, not a database foreign key — it is resolved in code by `claims/UserClaimsService` via `claims/UserClaimsDataProvider`.
