# Schema reference

spring-platform ships two schemas, one per module that needs persistent state.
Neither is created by hand — each module runs its own optional, embedded Flyway
instance, entirely independent of your application's own migrations and of each
other's. See [Schema migrations](../guides/schema-migrations.md) for how that
management works; this page documents only the tables themselves.

## `idempotency_keys` (platform-web)

Written by `com.g33ry.platform.web.idempotency.JdbcIdempotencyStore`. Migration
resource: `classpath:platform/web/schema/V1__idempotency.sql`. History table:
`platform_web_schema_history`.

```sql
CREATE TABLE idempotency_keys (
    id                     uuid PRIMARY KEY,
    idempotency_key        text NOT NULL,
    principal_subject      text NOT NULL,
    endpoint               text NOT NULL,
    request_hash           text NOT NULL,
    status                 text NOT NULL, -- 'IN_PROGRESS' | 'COMPLETED'
    response_status        integer,
    response_content_type  text,
    response_body          bytea,
    response_headers       text, -- JSON object of header name to list of values
    created_at             timestamptz NOT NULL,
    completed_at           timestamptz,
    expires_at             timestamptz NOT NULL,
    CONSTRAINT uq_idempotency_scope UNIQUE (idempotency_key, principal_subject, endpoint)
);

CREATE INDEX idx_idempotency_expires_at ON idempotency_keys (expires_at);
```

| Column | Written by | Purpose |
| --- | --- | --- |
| `id` | `begin` (insert) | Row identity, `UUID.randomUUID()`. |
| `idempotency_key` | `begin` | The client-supplied `Idempotency-Key` header value. |
| `principal_subject` | `begin` | The caller's `AppPrincipal.subject`, or the literal string `anonymous` when unauthenticated. Part of the dedupe scope. |
| `endpoint` | `begin` | `"${handlerClass}#${handlerMethod}"` — the resolved controller method. Part of the dedupe scope. |
| `request_hash` | `begin` | Base64 SHA-256 of the raw request body bytes — used to detect a payload mismatch under the same key. |
| `status` | `begin` (`IN_PROGRESS`), `complete` (`COMPLETED`) | Claim state. |
| `response_status`, `response_content_type`, `response_body`, `response_headers` | `complete` | The stored response, replayed byte-for-byte on a matching retry. `response_headers` excludes hop-by-hop/connection headers (see the [idempotency guide](../guides/idempotency.md#replay)). |
| `created_at` | `begin` | Insert time, from the injected `Clock`. |
| `completed_at` | `complete` | Completion time. |
| `expires_at` | `begin` | `created_at + ttl` (`platform.web.idempotency.ttl`, default 24h). |

**Unique constraint** `uq_idempotency_scope (idempotency_key, principal_subject, endpoint)`
is the concurrency primitive: `JdbcIdempotencyStore.begin` does an insert-first `INSERT`,
and the race loser reads the existing row back instead — this is what makes a concurrent
duplicate request return `409` rather than double-processing.

**Index** `idx_idempotency_expires_at` exists for a bulk cleanup job you write yourself —
see [Purge responsibility](../guides/idempotency.md#purge-responsibility). Eviction inside
the library is lazy and scoped: every `begin` call first deletes expired rows for that
exact `(idempotency_key, principal_subject, endpoint)` triple only, never a table-wide
sweep.

**Deprecated resource path**: `classpath:platform/schema/V1__idempotency.sql` — identical
DDL (only the header comment differs — the old copy still says "copy this file"), kept unchanged for projects still on the pre-0.3.0 copy-in workflow. Not
read by the current auto-migration; removed in a future release.

## `roles` / `role_permissions` / `user_roles` (platform-security)

Written by nobody at request time — see below. Migration resource:
`classpath:platform/security/schema/V1__roles.sql`. History table:
`platform_security_schema_history`.

```sql
CREATE TABLE roles (
    name        text PRIMARY KEY,
    description text NOT NULL,
    system      boolean NOT NULL DEFAULT false -- system roles are not editable in an admin UI
);

CREATE TABLE role_permissions (
    role_name text NOT NULL REFERENCES roles (name) ON DELETE CASCADE,
    authority text NOT NULL, -- validated against the module catalogues at startup
    PRIMARY KEY (role_name, authority)
);

CREATE TABLE user_roles (
    subject   text NOT NULL, -- AppPrincipal.subject
    role_name text NOT NULL REFERENCES roles (name),
    PRIMARY KEY (subject, role_name)
);
```

Deliberately **no tenant column anywhere** — roles are composed per subject; a
multi-tenant project adds its own tenant scoping on top (see
[`docs/tenancy.md`](../tenancy.md)) rather than this library assuming one.

| Table | Column | Meaning |
| --- | --- | --- |
| `roles` | `name` | Primary key, e.g. `"billing-admin"`. |
| `roles` | `description` | Human-readable label, e.g. for an admin UI. |
| `roles` | `system` | `true` marks a role not editable in an admin UI (default `false`). |
| `role_permissions` | `role_name` | FK to `roles.name`, `ON DELETE CASCADE`. |
| `role_permissions` | `authority` | An authority string, checked at boot against every registered `PermissionSet`. |
| `user_roles` | `subject` | `AppPrincipal.subject` — the caller this role assignment applies to. |
| `user_roles` | `role_name` | FK to `roles.name`. |

### Who reads this data, and when

**Boot only, not at request time.** `JdbcRoleAuthorityReader.allGrantedAuthorities()`
(`SELECT DISTINCT authority FROM role_permissions`) is used exclusively by
`PermissionRegistry`, an `ApplicationRunner` that runs once before the application
becomes ready. No class in `platform-security`'s main source ever queries `user_roles`
or joins it against `role_permissions` to compute a live caller's authorities.

This schema exists purely as a **boot-time consistency check**: no undeclared authority
in `role_permissions`, no endpoint requiring an authority nobody declared (see
[Authorization](../guides/authorization.md#permissionregistry)). **Resolving what
authorities a given caller actually has at request time is your `PrincipalDirectory`
implementation's job** — the library never joins these tables itself. If you want
`role_permissions`/`user_roles` to be the live source of a caller's `AppPrincipal.authorities`,
your `PrincipalDirectory` must query them (or cache the result) itself.

**Deprecated resource path**: `classpath:platform/schema/V1__roles.sql` — identical DDL
plus the same comment, kept for one more release; not read by the current auto-migration.

## The history-table / schema-management contract

Both modules follow the identical shape (see
[`docs/guides/schema-migrations.md`](../guides/schema-migrations.md) for the full
mechanism):

- Each module's Flyway instance has its **own history table**
  (`platform_web_schema_history`, `platform_security_schema_history`), never
  `flyway_schema_history` — so it never collides with your application's own Flyway or
  with the other module's.
- `platform.web.schema.management` / `platform.security.schema.management` accept
  `none` | `validate` (default) | `migrate`.
- `migrate` is safe to run repeatedly and detects a database that already has the table
  from the pre-0.3.0 copy-in workflow (no history table, but `idempotency_keys`/`roles`
  already exists) — it baselines at the version that table represents instead of
  re-running (and failing on) a `CREATE TABLE` that already succeeded.

## Upgrade path from hand-copied schemas

If your project copied `V1__idempotency.sql` / `V1__roles.sql` into your own Flyway
migrations directory before 0.3.0 (the old instruction), you do **not** need to drop
those tables or migrations. Set `platform.web.schema.management=migrate` /
`platform.security.schema.management=migrate`: on first run, each module's initializer
finds the table (`idempotency_keys` / `roles`) with no matching history table, baselines
its own history table at version `1` (recorded with `type = BASELINE`, not `SQL`), and
never re-runs the `CREATE TABLE`. Your own copied migration file can then be deleted at
your convenience — it's inert going forward either way, since your application's own
Flyway instance and each library's embedded instance track completely separate history
tables.
