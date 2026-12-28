# Run the library's migrations

Modules: `platform-web` (`idempotency_keys`), `platform-security` (`roles`/
`role_permissions`/`user_roles`). Both follow the identical mechanism described here.

The [Idempotency-Key filter](idempotency.md) and [role-based authorization](authorization.md)
each need a table, so each module owns and runs its own embedded Flyway instance with its
own history table. You copy no DDL, and a library schema change never collides with your
own migration numbering.

On this page you'll add Flyway, choose `validate`, `migrate` or `none`, run a
migrate-as-job step, and run your own Flyway against the same database.

## How

```yaml
platform:
  web:
    schema:
      management: validate   # default
  security:
    schema:
      management: validate   # default
```

Add Flyway to your **application's** dependencies (not the library's — it's an optional
dependency of each module):

```kotlin
dependencies {
    implementation(libs.flyway.core)
    runtimeOnly(libs.flyway.postgresql)
}
```

If `flyway-core` isn't on the classpath, both modules' schema auto-configuration is
entirely inert — no beans, no check, nothing. This is `@ConditionalOnClass(Flyway::class)`,
proven in each module's own `*SchemaFlywayAbsentTest`.

## Configuration

| Property | Values | Default | Effect |
| --- | --- | --- | --- |
| `platform.web.schema.management` | `none` \| `validate` \| `migrate` | `validate` | Governs the `idempotency_keys` schema. |
| `platform.security.schema.management` | `none` \| `validate` \| `migrate` | `validate` | Governs the `roles`/`role_permissions`/`user_roles` schema. |

- **`validate`** (the default, safe for normal boot) — fails the boot with a clear
  message naming the property if any migration is pending. Does not run migrations.
- **`migrate`** — runs pending migrations. Run this as its own migrate-as-job step
  before starting the application:
  ```bash
  java -jar app.jar --platform.web.schema.management=migrate --platform.security.schema.management=migrate
  ```
  not as part of normal application boot — a fleet of replicas all racing to migrate on
  startup is exactly what a separate migrate-as-job step avoids.
- **`none`** — skips the check entirely. Use when a separate process manages the schema
  and this instance should neither validate nor migrate.

## Ordering guarantee

Each module's schema initializer runs — deterministically — before:

1. That module's own beans that read the schema at startup (`IdempotencyStore`,
   `PermissionRegistry`).
2. Your **application's own** Flyway migration (`FlywayAutoConfiguration`'s
   `flywayInitializer`), if present.

This is enforced by a `BeanFactoryPostProcessor` that adds `dependsOn` to the relevant
bean definitions — not by hoping auto-configuration ordering happens to work out. See
`PlatformWebSchemaOrderingTest`/`PlatformSecuritySchemaOrderingTest` for the end-to-end
proof (an app-owned migration that references `idempotency_keys`/`roles` via a foreign
key succeeds only because the library's own schema ran first).

## Behaviour under failure

`validate` mode's failure message names the property, unlike Flyway's own default
`validate()` failure (which never mentions which property controls it):

```
platform-web schema has 1 pending migration(s) (1) - run with
platform.web.schema.management=migrate as a migrate-as-job step before starting the
application, or set platform.web.schema.management=none to skip this check
```

```
platform-security schema has 1 pending migration(s) (1) - run with
platform.security.schema.management=migrate as a migrate-as-job step before starting
the application, or set platform.security.schema.management=none to skip this check
```

## Upgrading from a hand-copied schema (pre-0.3.0)

If your project copied `V1__idempotency.sql` / `V1__roles.sql` into its own Flyway
migrations directory before 0.3.0, switching to `migrate` is safe and automatic: see
[Upgrade from 0.x](../upgrading.md#schema-from-a-hand-copied-schema-pre-030).

## Your own Flyway against the same database

If your application runs its own Flyway migrations against the same database (rather
than having none of its own, like the examples), set:

```yaml
spring:
  flyway:
    baseline-on-migrate: true
    baseline-version: 0   # required if your migrations start at V1, see below
```

From your application's own Flyway instance's point of view (its own, separate history
table), the schema is "non-empty with no history table" the first time it runs, because
the library tables were created by a **different** Flyway instance with a different
history table.

> [!CAUTION]
> **Set `baseline-version` below your first migration.** A baseline marks every version
> up to `baseline-version` as already applied, and the default is `1`. On a fresh
> database the library's tables exist before your Flyway runs, so it baselines at `1`
> and **silently skips your `V1__...`**: no error, a `BASELINE` row in
> `flyway_schema_history`, and your first tables missing.

`baseline-version: 0` keeps `V1` and everything after it. With timestamp versions
(`V20260101120000__...`) the default is already below them, but `0` is still safe.

A test that boots against an empty database and asserts that every one of your
migrations is in `flyway_schema_history` with `type = 'SQL'` catches this, and any
later change that brings it back. `PlatformWebSchemaBaselineTest` shows both outcomes.

If your application has no migrations of its own at all (both its tables come from
these two libraries), disable Boot's own Flyway integration entirely instead:

```yaml
spring:
  flyway:
    enabled: false
```

This is exactly what both [worked examples](../tutorial/example-apps.md)
do.

## Testing it

The real test, from [`PlatformWebSchemaInitializerTest`](../../platform-web/src/test/kotlin/hu/gergoimre/platform/web/schema/PlatformWebSchemaInitializerTest.kt):

<!-- include: platform-web/src/test/kotlin/hu/gergoimre/platform/web/schema/PlatformWebSchemaInitializerTest.kt#L35-L43 -->
```kotlin
    @Test
    fun `validate on a fresh schema fails boot naming the property when a migration is pending`() {
        assertThatThrownBy { PlatformWebSchemaInitializer(dataSource, SchemaManagement.VALIDATE) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("platform.web.schema.management")
            .hasMessageContaining("pending")

        assertThat(tableExists("idempotency_keys")).isFalse()
    }
```

Drive a real database (Testcontainers Postgres) for this — the check reads live schema
state via `flyway.info()`, so it isn't meaningfully testable against a mock.

## Gotchas

- The migration runs in the initializer's `init {}` block — constructing
  `PlatformWebSchemaInitializer`/`PlatformSecuritySchemaInitializer` performs the
  validate/migrate side effect immediately, not lazily on some later lifecycle callback.
- Schema files are **immutable once released** — a future column addition ships as
  `V2__...`, never an edit to `V1__idempotency.sql`/`V1__roles.sql`.
- Boot's own `FlywayAutoConfiguration` activates the moment `flyway-core` is on **any**
  module's test classpath and a `DataSource` bean exists — a pre-existing test that
  hand-seeds its schema via raw SQL (rather than Flyway) needs
  `spring.flyway.enabled=false` and both `platform.*.schema.management=none` to avoid a
  spurious "non-empty schema, no history table" failure.

## Next steps

- [Deploy and operate](../operations.md#migrate-as-job): run `migrate` as its own step
  before a rollout.
- [Database schema](../reference/schema.md): every table, column and index the
  migrations create.
- [Upgrade from 0.x](../upgrading.md): adopt `migrate` on a database with a hand-copied
  schema.
