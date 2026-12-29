---
description: "Liquibase, schema, and persistence standards for ed-idp."
globs:
  - "**/*.java"
  - "**/db/changelog/**"
  - "**/*.properties"
---

# Database Standards

## 1. Liquibase Migrations 🔴 MUST

- Schema is managed by **Liquibase**, not Flyway/JPA DDL (`spring.liquibase.enabled=true`,
  change log `classpath:db/changelog/db.changelog-master.yaml`).
- The master change log includes the `ed-iam-management` dependency changelog
  (`db/changelog/iam/db.changelog-iam.json`) followed by project changelogs under
  `db/changelog/idp/`.
- Add changes as a new uniquely identified changeSet file (do not edit applied changesets); use
  `id` like `YYYYMMDDNN-<description>` and `author: edmaputra`.
- Prefer `createTable`, `addColumn`, `createIndex`, `addUniqueConstraint` with explicit
  constraint names. Migrations must work on H2 and PostgreSQL (avoid vendor-only SQL unless
  guarded).
- Every new file must be included in `db.changelog-master.yaml`.

```yaml
# ✅ GOOD
databaseChangeLog:
  - changeSet:
      id: 2026122701-create-signing-keys
      author: edmaputra
      changes:
        - createTable:
            tableName: signing_keys
```

## 2. Schema Conventions 🔴 MUST

- Table names `snake_case`, plural where natural (`oauth2_registered_client`,
  `user_profile_attributes`, `signing_keys`).
- Column names `snake_case`; boolean columns `is_*`/adjective (`email_verified`); timestamps
  `TIMESTAMP WITH TIME ZONE`.
- Tenant-owned tables have `tenant_id VARCHAR` NOT NULL and a composite index/unique constraint
  leading with `tenant_id`. Note legacy exception: `user_profiles` uses `tenant` — keep code
  consistent with the actual column until a migration renames it.
- Primary keys explicit (`PRIMARY KEY`), lengths on every `VARCHAR`, defaults for timestamps
  where useful (`defaultValueComputed: CURRENT_TIMESTAMP`).
- Unique constraints and indexes are named (`ux_...`, `ix_...`), never anonymous.

## 3. Persistence Access 🔴 MUST

- Application models use Spring Data JPA (`UserProfile`, `UserProfileAttribute`,
  `ClaimInclusionRule`); Spring Authorization Server state uses its JDBC stores through the
  tenant-aware wrappers.
- New persistence code must not use `ddl-auto` to create tables; schema changes go through
  Liquibase.
- SQL via `JdbcTemplate` uses placeholders (`?`) and explicit tenant predicates; keep SQL readable
  with text blocks. The only exception is a documented scheduler discovery query returning tenant
  identifiers only (see `multi-tenancy-and-audit.md` §3); it must be followed by tenant-scoped
  reads/writes.
- Entities are not exposed over HTTP; map to records/DTOs. Keep `spring.jpa.open-in-view=false`.

## 4. Test & Runtime Data 🔴 MUST

- Default runtime database is H2 in-memory (`jdbc:h2:mem:authdb...`). Tests must not assume
  PostgreSQL-specific behaviour.
- Integration tests that override datasource properties use a unique `spring.datasource.url`
  to avoid H2 state leaking across Spring contexts.
- Never seed production credentials; `edidp.seeding.enabled` seeds development clients/users only.
