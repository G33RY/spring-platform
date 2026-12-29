# 04. Database

**Step 4 of 14.** This page sets up the database roles, the project's migrations and the migrate job.

Two roles: `app_owner` owns the schema and runs migrations; `app_rw` is the runtime role and cannot alter DDL. Migrations are Flyway SQL under `db/migration`, numbered `V<yyyyMMddHHmm>__<snake_case>.sql`. Never edit a released file; ship a new version.

The libraries' tables (`idempotency_keys`, `roles`, `role_permissions`, `user_roles`) are **not** project migrations: each library runs its own Flyway instance with its own history table, before the app's Flyway, controlled by `platform.web.schema.management` and `platform.security.schema.management` (`validate` at boot, `migrate` in the migrate job). The project never copies library SQL.

## Migrations to create, in this order

| File | Source |
|---|---|
| `V202608280005__service_clients.sql` | below |
| `V202608280006__grants.sql` | below |
| `V202608280007__event_publication.sql` | the `schemas/v2/schema-postgresql*.sql` resources of `spring-modulith-events-jdbc` ([§7](07-events.md)) |
| `V202608280008__event_publication_cold.sql` | [§7](07-events.md) |
| `V202608280009__job_run.sql` | below ([§8](08-background-work.md)) |
| `V202608280010__tenancy_principals.sql` | multi-tenant only ([§12](12-multi-tenant.md)) |
| `V202608280011__<module>.sql` … | one per domain module, generated from its entities ([§6](06-domain-module.md)), plus its retry tables ([§8](08-background-work.md)) |
| `R__seed_roles.sql` | repeatable: system roles and their authorities (below) |

**`V202608280005__service_clients.sql`**

```sql
-- machine callers (PrincipalKind.SERVICE); subject == client_id
CREATE TABLE service_clients (
    client_id   text PRIMARY KEY,
    description text NOT NULL,
    enabled     boolean NOT NULL DEFAULT true
    -- multi-tenant: add  , tenant_id uuid NOT NULL  here (§12)
);
CREATE TABLE service_client_roles (
    client_id text NOT NULL REFERENCES service_clients (client_id) ON DELETE CASCADE,
    role_name text NOT NULL REFERENCES roles (name),
    PRIMARY KEY (client_id, role_name)
);
```

**`V202608280006__grants.sql`**

```sql
-- app_rw is the runtime LOGIN role (password rotated by the deployment, this value is for local only).
-- Never write a dollar sign followed by a brace in a migration, not even in a comment: Flyway substitutes placeholders before parsing.
DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'app_rw') THEN CREATE ROLE app_rw LOGIN PASSWORD 'app_rw'; END IF; END $$;
GRANT USAGE ON SCHEMA public TO app_rw;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO app_rw;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO app_rw;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO app_rw;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO app_rw;
REVOKE ALL ON flyway_schema_history FROM app_rw; GRANT SELECT ON flyway_schema_history TO app_rw;
```

**`V202608280009__job_run.sql`**

```sql
-- one row per run of a ScheduledJob (§8); written by JobRunner, read by operators
CREATE TABLE job_run (
    id          uuid PRIMARY KEY,
    job_name    text NOT NULL,
    node_id     text NOT NULL,
    status      text NOT NULL CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED', 'TIMED_OUT', 'ABORTED')),
    started_at  timestamptz NOT NULL,
    deadline_at timestamptz NOT NULL,
    finished_at timestamptz,
    error       text
);
CREATE INDEX job_run_by_job ON job_run (job_name, started_at DESC);
CREATE INDEX job_run_running ON job_run (job_name) WHERE status = 'RUNNING';
```

**`R__seed_roles.sql`** — regenerate whenever a permission enum changes

```sql
INSERT INTO roles (name, description, system) VALUES
  ('admin',  'Everything',        true),
  ('member', 'Day-to-day usage',  true),
  ('service','Machine callers',   true)
ON CONFLICT (name) DO UPDATE SET description = EXCLUDED.description, system = EXCLUDED.system;

-- one row per (role, authority); authorities must exist in a module permission enum (PermissionRegistry checks at boot)
INSERT INTO role_permissions (role_name, authority) VALUES
  ('admin',  '{{prefix}}:account:read'),
  ('admin',  '{{prefix}}:account:create'),
  ('admin',  '{{prefix}}:account:update'),
  ('member', '{{prefix}}:account:read')
ON CONFLICT DO NOTHING;
DELETE FROM role_permissions WHERE role_name IN ('admin','member','service')
  AND (role_name, authority) NOT IN (('admin','{{prefix}}:account:read'),('admin','{{prefix}}:account:create'),
                                     ('admin','{{prefix}}:account:update'),('member','{{prefix}}:account:read'));
```

## Table conventions for module migrations

- Primary keys `id uuid PRIMARY KEY` (UUIDv7 generated in Kotlin from the injected clock with `Ids.newId(clock)`, [§5](05-platform-wiring.md) — not Postgres 18's `uuidv7()`, which would read the database's clock instead of the one tests control).
- `created_at timestamptz NOT NULL`, `updated_at timestamptz NOT NULL`, `version bigint NOT NULL DEFAULT 0` for optimistic locking (ETag = version, [§6](06-domain-module.md)).
- jOOQ generates `OffsetDateTime` for `timestamptz`. Every `TableField` type parameter is nullable regardless of `NOT NULL`, and so is a record attribute whose column has a `DEFAULT` (read it with `checkNotNull(...)`).
- The domain uses `Instant`; convert only at the repository boundary with two private extensions, `Instant.toDb() = atOffset(ZoneOffset.UTC)` and `OffsetDateTime.toInstant()`, and `filterNotNull()` results of `fetch(field)`. Do not configure a jOOQ `forcedType` converter: it would have to compile before codegen, which is circular in a single module.
- Monetary values as `numeric(19,4)` + `currency char(3)`, read into `platform-core`'s `Money(amount, CurrencyCode.of(code))`. A column whose currency the schema fixes (`net_huf`) needs no currency column. Statutory rounding is `roundedTo`/`roundedToStep` with an explicit `RoundingMode`, never `scaledToCurrency` (the ISO minor unit is a presentation convention).
- Keyset-paginated lists need an index on `(created_at, id)`.
- Soft delete only when the domain requires it; then `deleted_at timestamptz` and a partial index `WHERE deleted_at IS NULL`.
- Work that is retried (an outbound call, a delivery) is a table with `status`, `attempts`, `next_attempt_at`, `last_error` and a partial index on `next_attempt_at WHERE status = 'PENDING'` ([§8](08-background-work.md)).

## Migrate as a job

In non-local environments the container's entrypoint is the same jar. Run migrations before rollout with `java -jar app.jar --spring.main.web-application-type=none --spring.datasource.username=app_owner --spring.datasource.password=$OWNER_PW --platform.web.schema.management=migrate --platform.security.schema.management=migrate --app.jobs.enabled=false --app.migrate-only=true`.

The app itself boots with `app_rw`, every schema owner validating only, so a deploy that skipped the job stops at boot with the property named. `{{App}}Application` honours `app.migrate-only` by exiting after context start ([§5](05-platform-wiring.md)); `app.jobs.enabled=false` keeps the job scheduler ([§8](08-background-work.md)) from starting in that short-lived context.

## Next steps

- [05. Platform wiring](05-platform-wiring.md): the beans and classes the libraries ask the project for.
- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [Run the library's migrations](../guides/schema-migrations.md): how the libraries' own schema runs next to yours.
