# 12. Multi-tenant add-on

**Step 12 of 14.** This page sets up what `{{tenancy}} = multi` adds; skip it for a single-tenant project.

Apply only when `{{tenancy}} = multi`. The libraries stay unchanged; everything below is project code.

1. `platform/tenancy/Tenancy.kt`: declare `@JvmInline value class TenantId(val value: UUID)` (spring-platform has no tenant type; its tenancy guide uses the same shape) and add `val AppPrincipal.tenantId: TenantId get() = TenantId(UUID.fromString(requireAttribute("tenant")))`, plus a `CurrentTenant` holder (`ScopedValue` or `ThreadLocal`) with `runWithTenant(id) { }` for code that runs outside a request.
2. Migration `V202608280010__tenancy_principals.sql`: `ALTER TABLE user_roles ADD COLUMN tenant_id uuid NOT NULL; CREATE UNIQUE INDEX user_roles_one_tenant ON user_roles (subject, tenant_id);` (`user_roles` belongs to platform-security's own migrations, so the project alters it in its own migration and never edits the library's) and `tenant_id` on `service_clients` ([§4](04-database.md)).
    - One subject belongs to one tenant: enforce it with a unique index on `(subject)` if that is the product rule, otherwise `ORDER BY` in the directory query so resolution is deterministic.
    - `JdbcPrincipalDirectory` then sets `attributes = mapOf("tenant" to tenantId.toString())`.
3. Every tenant-scoped table has `tenant_id uuid NOT NULL`, `ENABLE ROW LEVEL SECURITY`, and `CREATE POLICY tenant_isolation ON <t> USING (tenant_id = current_setting('app.tenant_id')::uuid)`. `app_rw` must not be the table owner (owners bypass RLS) — the grants migration already guarantees that.
4. `platform/tenancy/TenantConnectionInterceptor.kt`: a jOOQ `ExecuteListener` bean that, at `executeStart`, runs `SELECT set_config('app.tenant_id', ?, true)` as a bound `PreparedStatement` on the same connection (`SET LOCAL` cannot take a bind parameter, and a plain `Statement` mixes wire protocols with jOOQ's prepared statements and closes them).
    - The tenant comes from `CurrentTenant`, which a request filter fills from the `AppPrincipal`; a tenant-scoped statement with no tenant set throws.
    - **Hard rule, not hygiene: `set_config(..., true)` is transaction-local, so every tenant-scoped database access must run inside an explicit transaction** (`@Transactional(readOnly = true)` on reads included).
    - Outside one, `set_config` and the query are two separate implicit transactions and Postgres discards the setting before the query runs, so the access fails loudly (`unrecognized configuration parameter`, or `invalid input syntax for type uuid: ""` if a prior transaction on the same pooled connection had set and released it — both are the correct failure, do not assert on one specific message).
    - **Never respond to that failure by changing the third argument to `false` (session scope)** — session scope persists across statements, which on a pooled connection leaks one request's tenant into whichever unrelated request borrows that connection next; that is strictly worse than the loud failure it would appear to fix.
5. Anything that runs outside a request carries the tenant explicitly: every retry table ([§8](08-background-work.md)) is tenant-scoped like any other (`tenant_id`, RLS), and every cross-module `DomainEvent` payload carries `tenantId: UUID` because a listener has no request context (the listener wraps its work in `runWithTenant`).
6. Jobs have no request context either. A job over tenant-scoped data (a retry job included) never queries across tenants: a `TenantsRepository.allTenantIds()` reads `SELECT DISTINCT tenant_id FROM user_roles` (not RLS-protected) and the job loops `runWithTenant(id) { }` per tenant, calling `context.checkDeadline()` between tenants. `job_run` itself is not tenant-scoped. `app_rw` stays a plain role without `BYPASSRLS`.
7. ArchUnit rule: no `@Repository` outside the modules listed in a `TENANT_SCOPED_MODULES` constant may depend on a tenant-scoped table's generated jOOQ class (ArchUnit cannot see SQL, so the rule is structural).
    - Plus a `TenancyTest` that, per tenant-scoped table, proves two tenants see disjoint rows, that a tenant-scoped read issued outside an explicit transaction fails (item 4's hard rule), and that a query with no tenant set throws rather than silently returning nothing (only reachable with the strict `current_setting` in item 3 — never the `missing_ok` form).

## Next steps

- [13. Library reference](13-library-reference.md): the spring-platform API the generated code relies on.
- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [Build a multi-tenant app](../tenancy.md): the tenancy pattern this add-on applies.
