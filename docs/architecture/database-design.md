# Wedora – Database Design

> **Implementation status (WED-004):** the database contains two implemented tables, `tenants` and `users` (migration `V1__create_tenants_and_users.sql`). **All other entities in this document are planned and do not exist yet.** Each is created by a versioned migration in the ticket that needs it, and the design may be refined at that point.

## 1. Architecture overview

- **PostgreSQL 16**, one database, one schema (`public`), shared by all tenants (shared-database, shared-schema multi-tenancy).
- **Flyway** owns the schema. Migrations run automatically at application startup. Hibernate only *validates* (`ddl-auto: validate`) and never creates or alters objects.
- The backend is a modular monolith; each module owns its tables, and cross-module references are foreign keys to another module's primary key only.
- Media binaries (photographs) are **not** stored in the database; only metadata and a storage key.

### Implemented vs planned

| Object | Status |
|---|---|
| Flyway integration, `flyway_schema_history` (created by Flyway itself when migrations first run) | Implemented infrastructure |
| `tenants`, `users` | **Implemented (V1, WED-004)** – see section 8 |
| `weddings`, `wedding_events`, `invitation_templates`, `invitations`, `media_assets`, `guests`, `rsvps`, `plans`, `subscriptions`, `payments`, `audit_logs` | **Planned – not implemented** |

## 2. Planned entity-relationship model

```mermaid
erDiagram
    tenants ||--o{ users : "has (customer users)"
    tenants ||--o{ weddings : owns
    tenants ||--o{ subscriptions : has
    weddings ||--o{ wedding_events : has
    weddings ||--o{ invitations : has
    weddings ||--o{ media_assets : has
    weddings ||--o{ guests : has
    invitation_templates ||--o{ invitations : "used by"
    guests ||--o{ rsvps : submits
    wedding_events |o--o{ rsvps : "optionally per event"
    plans ||--o{ subscriptions : "defines"
    subscriptions ||--o{ payments : "paid by"
    users ||--o{ audit_logs : "acts in"
    tenants |o--o{ audit_logs : "scopes"

    tenants { uuid id PK }
    users { uuid id PK "tenant_id NULL for admins" }
    weddings { uuid id PK "tenant_id" }
    wedding_events { uuid id PK "tenant_id, wedding_id" }
    invitation_templates { uuid id PK "global, no tenant" }
    invitations { uuid id PK "tenant_id, wedding_id, template_id" }
    media_assets { uuid id PK "tenant_id, wedding_id" }
    guests { uuid id PK "tenant_id, wedding_id" }
    rsvps { uuid id PK "tenant_id, guest_id" }
    plans { uuid id PK "global" }
    subscriptions { uuid id PK "tenant_id, plan_id" }
    payments { uuid id PK "tenant_id, subscription_id" }
    audit_logs { uuid id PK "tenant_id NULL for platform actions" }
```

## 3. Planned core entities

| Entity | Purpose and key design points | Cardinality |
|---|---|---|
| `tenants` | One customer account (a couple/customer). The tenant boundary. Status (`active`/`suspended`), soft-deletable. | root |
| `users` | All people who can log in: Wedora administrators (`tenant_id` NULL) and customer users (`tenant_id` set). Unique login e-mail (case-insensitive). Holds `password_hash`, `role`, and the provisioning-workflow fields below. | tenant 1—N users |
| `weddings` | A wedding owned by a tenant: couple names, optional wedding date, status. | tenant 1—N weddings |
| `wedding_events` | Ceremony, reception, etc. Start instant as `timestamptz` plus an IANA `timezone` (default `Asia/Colombo`), venue details. | wedding 1—N events |
| `invitation_templates` | Predefined designs managed by admins. **Global** (no tenant). Versioned/activatable. | template 1—N invitations |
| `invitations` | A wedding's invitation: chosen template, customization content (`jsonb`), publication state, and a **globally unique public slug**. | wedding 1—N invitations (at most one published) |
| `media_assets` | Metadata for uploaded files: storage key, content type, byte size, optional checksum. | wedding 1—N assets |
| `guests` | Invitees of a wedding: name, contact details, party size allowed. | wedding 1—N guests |
| `rsvps` | A guest's response (status, attending count, message), optionally per event. | guest 1—N rsvps (unique per guest/event) |
| `plans` | Global catalogue of subscription plans (price, currency, limits). | plan 1—N subscriptions |
| `subscriptions` | A tenant's plan with validity period and status. | tenant 1—N subscriptions |
| `payments` | Payment records against a subscription: `numeric(12,2)` amount, ISO-4217 currency (`LKR`), method, status, reference. Never deleted. | subscription 1—N payments |
| `audit_logs` | Append-only record of security- and business-relevant actions: actor, tenant, action, entity type/id, `occurred_at`, `details jsonb`. | N—1 users, N—1 tenants |

### Supporting the account-provisioning workflow

Admin creates account → temporary credentials → first login → forced password change. The planned `users` columns:

- `password_hash` (never plaintext; algorithm decided in the authentication ticket)
- `must_change_password boolean NOT NULL DEFAULT true` – true for every new account (fail-safe default), cleared on password change
- `temporary_password_issued_at timestamptz`, `password_changed_at timestamptz`, `last_login_at timestamptz`
- `created_by` (FK to the creating admin user), plus `status`/`is_active`

Customers have no self-registration path: rows in `users`/`tenants` are only ever inserted by the admin provisioning use case. This is an application rule; the schema merely supports it.

## 4. Multi-tenant data isolation

**Strategy: shared database, shared schema, `tenant_id` discriminator** on every tenant-owned table. Chosen for operational simplicity and low cost at Wedora's expected scale; schema-per-tenant or database-per-tenant would multiply migration and backup effort without a present need.

Planned mechanisms:

1. **`tenant_id uuid NOT NULL REFERENCES tenants(id)`** on all tenant-owned tables (`weddings`, `wedding_events`, `invitations`, `media_assets`, `guests`, `rsvps`, `subscriptions`, `payments`; nullable on `users` and `audit_logs`, where NULL means a platform-level actor/event).
2. **Composite foreign keys for integrity across tenants.** Parents declare `UNIQUE (tenant_id, id)`; children reference `(tenant_id, parent_id)`. Example: `guests (tenant_id, wedding_id) → weddings (tenant_id, id)`. The database then rejects a guest whose tenant differs from its wedding's tenant.
3. **Tenant-scoped uniqueness** where the business rule is per tenant (e.g. a guest e-mail within one wedding: `UNIQUE (wedding_id, lower(email))`). Rules that must be globally unique (user login e-mail, public invitation slug) are global.
4. **Leading `tenant_id` in indexes** for the dominant access paths, e.g. `(tenant_id, wedding_id)`.
5. **Global (non-tenant) tables:** `invitation_templates`, `plans`.

### Limitations – what is NOT enforced

A `tenant_id` column does **not** by itself isolate data. Until the following exist, no isolation is enforced:

- **Authentication and tenant resolution** (future tickets) must derive the tenant from the authenticated principal – never from request input.
- **Application-level filtering:** every repository query on a tenant-owned table must be tenant-scoped. This must be made structural (a shared tenant-aware base for queries, or Hibernate filters) and covered by cross-tenant tests, because a forgotten `WHERE tenant_id = ?` leaks data.
- **Public invitation pages** are intentionally cross-tenant reads by slug and must expose only published invitation data.
- **PostgreSQL Row-Level Security** is a candidate defence-in-depth layer (policies on `tenant_id` using a per-transaction setting). It is not part of this design yet because it needs a non-owner runtime role and careful connection-pool handling; revisit with the authentication work.
- Composite FKs protect parent/child consistency only; they do not stop a buggy query from reading another tenant's rows.

## 5. Conventions

### Primary keys
`id uuid PRIMARY KEY DEFAULT gen_random_uuid()` (built into PostgreSQL 13+, no extension). UUIDs avoid enumerable identifiers in public URLs and simplify future data movement. Trade-off: random UUIDs have worse index locality than sequences; if a table grows large enough for this to matter, generate time-ordered UUIDs (v7) in the application instead. Pure link tables, if any, use composite keys.

### Naming
- Tables and columns: `snake_case`, tables plural (`weddings`), no reserved words (`user` is reserved, hence `users`; avoid `order`, `group`, `table`).
- Foreign keys: `<referenced_singular>_id` (`wedding_id`). Booleans: `is_`/`has_` prefix or a clear predicate (`is_active`, `must_change_password`).
- Timestamps: `created_at`, `updated_at`, `deleted_at`, plus domain names ending in `_at`.
- **Explicit constraint and index names** (never rely on generated names):
  `pk_<table>`, `fk_<table>__<referenced_table>` (add the column if ambiguous), `uq_<table>__<columns>`, `ck_<table>__<rule>`, `ix_<table>__<columns>`.
- Enumerations: `text` with a named `CHECK` constraint (easier to migrate than PostgreSQL `ENUM`).

### Data types
`uuid` ids; `text` for strings (limits via `CHECK` when a real rule exists); `citext` is avoided to skip an extension — use `lower(col)` unique indexes; `timestamptz` for instants; `date` for calendar dates; `numeric(12,2)` for money with a separate `char(3)` currency; `jsonb` only for genuinely schemaless customization content; `bigint` for byte sizes and counters.

### Timestamps and time zones
All instants are `timestamptz`, stored and exchanged in UTC (`hibernate.jdbc.time_zone: UTC`; Java `Instant`/`OffsetDateTime`). Wedding events additionally store an IANA zone name (default `Asia/Colombo`) so local display times are unambiguous. Defaults use `now()`. Plain `timestamp` (without zone) is not used for real points in time.

### Audit fields
Mutable business tables carry `created_at timestamptz NOT NULL DEFAULT now()`, `updated_at timestamptz NOT NULL DEFAULT now()` (set by the application/JPA auditing), `created_by`/`updated_by uuid` (nullable FK to `users`), and a `version bigint` for optimistic locking where concurrent edits are plausible. Who-did-what history for sensitive actions goes to `audit_logs`, not to extra columns.

### Soft deletion
Used only where recovery or retention matters: `tenants`, `users`, `weddings`, `guests` via `deleted_at timestamptz NULL`. Unique constraints on these tables are **partial unique indexes** `WHERE deleted_at IS NULL` so a deleted value can be reused. Not soft-deleted: `payments` and `audit_logs` (immutable, never deleted), and dependent rows that are removed with their parent. Repositories must filter `deleted_at IS NULL` by default. Personal data erasure requests (e.g. guest details) need a separate hard-delete/anonymise path.

### Indexing strategy
Every FK column gets an index (PostgreSQL does not create them automatically), leading with `tenant_id` where it exists. Add a further index only for a known query path; verify with `EXPLAIN` before adding. Unique indexes double as lookup indexes (login e-mail, public slug). Partial indexes for "active" subsets. `audit_logs` is indexed by `(tenant_id, occurred_at)` and is a candidate for time-based partitioning if it grows large.

## 6. Migration strategy

- **Flyway**, location `backend/src/main/resources/db/migration/`, files `V<n>__<description>.sql` (e.g. `V1__create_tenants.sql`), sequential integers, lowercase snake_case description. Each migration is small and covers one concern.
- **Applied migrations are immutable.** Fix mistakes with a new migration. `validate-on-migrate` stays on, so a modified or missing applied migration stops application startup. `clean` is disabled; `out-of-order` and `baseline-on-migrate` are off.
- **Migrations run at startup** with the application's datasource. When a restricted runtime role is introduced (with row-level security or hardening work), use a separate migration role.
- **Compatible changes** (expand → migrate → contract) so the previous application version keeps working during a rolling deployment; destructive changes are done in a later migration once nothing uses the old structure.
- **Review rule:** a schema change without a migration, or a migration without constraint/index names following the conventions above, is rejected in review.
- Tests: the Testcontainers-based suite runs against a real PostgreSQL 16 and applies the migrations from scratch.
- No empty or placeholder migrations are created. The first migration will arrive with the first ticket that needs a table.

## 7. Backup and recovery considerations

- Local development: use `pg_dump` before risky experiments (see README). The Docker volume is not a backup.
- Production (future): scheduled logical backups (`pg_dump`) plus physical base backups with WAL archiving for point-in-time recovery; encrypted, stored off the database host, with a retention policy.
- **Restores must be tested** periodically; an untested backup is not a backup.
- Take a backup before applying migrations to production data. Because migrations are forward-only, recovery from a bad migration is restore-then-fix, or a corrective forward migration.
- Photographs live in object/file storage and need their own backup/versioning; the database only holds their metadata.
- Document recovery objectives (RPO/RTO) before launch.

## 8. Implemented schema (V1, WED-004)

Created by `V1__create_tenants_and_users.sql`; mapped by the entities `Tenant` and `UserAccount` in `com.wedora.modules.customer`. See [customer-account-provisioning.md](customer-account-provisioning.md) for the workflow.

**`tenants`** – a customer account / tenant boundary.

| Column | Type | Notes |
|---|---|---|
| `id` | `uuid` PK (`pk_tenants`) | `gen_random_uuid()` default; the application generates it |
| `status` | `text` NOT NULL, default `ACTIVE` | `ck_tenants__status`: `ACTIVE`, `SUSPENDED` |
| `created_at`, `updated_at` | `timestamptz` NOT NULL, default `now()` | |
| `created_by` | `uuid` NULL | FK `fk_tenants__users_created_by` → `users(id)`; the creating administrator |

**`users`** – people who can log in.

| Column | Type | Notes |
|---|---|---|
| `id` | `uuid` PK (`pk_users`) | |
| `tenant_id` | `uuid` NULL | FK `fk_users__tenants` → `tenants(id)`; NULL for administrators |
| `role` | `text` NOT NULL | `ck_users__role`: `ADMIN`, `CUSTOMER` |
| `full_name` | `text` NOT NULL | |
| `email` | `text` NOT NULL | `uq_users__email` UNIQUE; `ck_users__email_normalized` requires trimmed lower-case |
| `phone_number` | `text` NULL | `ck_users__phone_e164`: `^\+[1-9][0-9]{7,14}$` when present |
| `password_hash` | `text` NOT NULL | `{bcrypt}...`; never plain text |
| `must_change_password` | `boolean` NOT NULL, default `true` | |
| `temporary_password_issued_at` | `timestamptz` NULL | for future temporary-password expiry |
| `is_active` | `boolean` NOT NULL, default `true` | login is refused when false |
| `last_login_at` | `timestamptz` NULL | added by `V2__add_last_login_to_users.sql` (WED-005); set on each successful login |
| `password_changed_at` | `timestamptz` NULL | added by `V3__add_password_changed_at_to_users.sql` (WED-006); set when the user changes their password, null while the provisioned password is still in use |
| `created_at`, `updated_at` | `timestamptz` NOT NULL, default `now()` | |
| `created_by` | `uuid` NULL | FK `fk_users__users_created_by` → `users(id)` |

Cross-column rule `ck_users__role_tenant`: `ADMIN` ⇒ `tenant_id IS NULL`; `CUSTOMER` ⇒ `tenant_id IS NOT NULL`.

**Relationship:** `tenants` 1 — N `users`. Provisioning creates one of each.

**Indexes:** the primary keys and `uq_users__email`, plus `ix_users__tenant_id`, `ix_users__created_by`, `ix_tenants__created_by` (foreign-key columns).

**Deliberate omissions (add by later migration when needed):** soft deletion (`deleted_at`, partial unique indexes), `updated_by`, `version`, the composite `UNIQUE (tenant_id, id)` keys for tenant-owned child tables, and `audit_logs`. Tenant isolation is still **not enforced** by this schema; see section 4.
