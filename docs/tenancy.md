# Build a multi-tenant app

spring-platform is deliberately **tenant-agnostic**: no `src/main` line in
`platform-core`, `platform-web`, `platform-security` or `platform-observability` knows
what a tenant is. Tenancy varies too much between projects for one built-in shape to fit
(see [the FAQ](faq.md#why-isnt-there-a-tenantid-field-on-appprincipal)).

On this page you'll see the rule, then add the three pieces a multi-tenant project needs
on top — worked from [`examples/multi-tenant`](../examples/multi-tenant), a runnable app
you can read alongside this page.

## The rule

`AppPrincipal` — the one type every module downstream of authentication depends on —
carries only:

```kotlin
data class AppPrincipal(
    val subject: String,
    val kind: PrincipalKind,
    val authorities: Set<String> = emptySet(),
    val attributes: Map<String, String> = emptyMap(),
)
```

There is no `tenantId` field, and there will not be one. `attributes` is a flat,
opaque `Map<String, String>` — the library never reads a key out of it, never
validates its shape, never branches on its contents. It exists purely so a consuming
project can carry whatever per-request context it needs (tenant id, region,
feature-flag cohort, ...) without a library change.

The library-wide check: before every PR, grep `src/main` of every artifact for
`tenant`. The only allowed hits are KDoc/comments describing this pattern (there are
a few — in `AppPrincipal`'s own doc comment, in `platform-security`'s roles schema
comment, in `platform-observability`'s `RequestContextContributor` doc comment).
Anything else is a rule violation.

## Why

Pushing tenancy into `attributes` means every shape of tenancy (none, by customer, by
region *and* customer, or not called "tenant" at all) is just "read a different key" in
application code. The library never has an opinion, and never needs a breaking change
when a project's tenancy model changes. The [FAQ](faq.md#why-isnt-there-a-tenantid-field-on-appprincipal)
and the [design ADR](adr/0001-design.md#tenant-agnostic-by-construction) have the full
reasoning.

## What a single-tenant project does

Nothing. `examples/single-tenant` uses `AppPrincipal` exactly as the library defines
it — `attributes` stays empty, nothing downstream ever asks for a tenant.

## What a multi-tenant project adds

Three things, all in **application code**, demonstrated end to end in
[`examples/multi-tenant`](../examples/multi-tenant):

### 1. A `TenantId` type and an extension property

```kotlin
// examples/multi-tenant — application code, not library code
@JvmInline
value class TenantId(val value: String)

val AppPrincipal.tenantId: TenantId
    get() = TenantId(requireAttribute("tenant"))
```

`requireAttribute` (defined on `AppPrincipal` in `platform-core`) throws a named
`NoSuchElementException` if the `"tenant"` attribute is missing — the project chooses
that key name and that failure behavior; the library only offers the lookup helper.

### 2. A `PrincipalDirectory` that populates the attribute

`platform-security` never looks a principal up itself — it calls the project's own
`PrincipalDirectory` with a verified claim and renders whatever `AppPrincipal` comes
back. A multi-tenant `PrincipalDirectory` implementation is where the tenant
attribute gets set, from wherever that project's user store keeps it:

```kotlin
AppPrincipal(
    subject = "acme-demo@example.com",
    kind = PrincipalKind.HUMAN,
    authorities = setOf(AppPermission.NOTES_READ.authority),
    attributes = mapOf("tenant" to "acme"),
)
```

### 3. Data access scoped by `tenantId`

Every read and write that touches tenant-scoped data goes through `principal.tenantId`
at the boundary. `examples/multi-tenant`'s `NotesController` shows the shape at its
smallest — an in-memory repository keyed by `TenantId`:

```kotlin
@GetMapping("/notes")
@HasAuthority("app:notes:read")
fun notes(principal: AppPrincipal): NotesResponse =
    NotesResponse(notes.findAllFor(principal.tenantId))
```

A real Postgres-backed project generalizes the same idea into a row-level-security
(RLS) policy, set on the connection by a per-statement hook (e.g. a jOOQ
`ExecuteListener`'s `executeStart`) as a bound `PreparedStatement`:

```sql
SELECT set_config('app.tenant_id', ?, true)
```

The trailing `true` makes this **transaction-local** (`set_config`'s equivalent of
`SET LOCAL`, which cannot itself take a bind parameter). That has a direct
consequence, and it is a hard rule, not hygiene:

> [!WARNING]
> **Every tenant-scoped database access must run inside an explicit transaction** —
> `@Transactional(readOnly = true)` on a read is load-bearing here, not decoration.
> Outside an explicit transaction, `set_config` and the query that follows it are two
> separate implicit transactions, so Postgres discards the setting before the query
> runs, and the query fails immediately.
>
> It fails with `unrecognized configuration parameter` the first time nothing has ever
> set it on that connection, and with `invalid input syntax for type uuid: ""` if a
> *previous* transaction on the same pooled connection had set and then released it.
> Both are the correct, loud failure this design wants — a read that forgets the
> annotation breaks at the first tenant-scoped statement, not silently.
>
> **Do not "fix" that failure by switching to `is_local => false` (session scope).**
> Session scope does persist across statements — which is exactly why it is wrong: on
> a pooled connection, the tenant setting then leaks to whichever unrelated request
> borrows that connection next. That is the worst available outcome, and it is more
> tempting than it sounds precisely because it makes the loud failure go away.

The policy itself must use **strict** `current_setting`, never the `missing_ok`
two-argument form and never `nullif(current_setting(...), '')`:

```sql
ALTER TABLE notes ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON notes
    USING (tenant_id = current_setting('app.tenant_id')::text);
```

> [!CAUTION]
> `current_setting('app.tenant_id', true)` turns a missing tenant into an empty result
> set — indistinguishable from a legitimately empty tenant, and it gets debugged as a
> data problem instead of the access-control bug it actually is. The strict,
> one-argument form throws instead, which is what you want: a missing tenant setting
> must be impossible to mistake for "no rows".

That way tenant isolation is enforced by the database itself, not by remembering to
add a `WHERE tenant_id = ?` to every query. `platform-security`'s `role_permissions`
schema (`V1__roles.sql`) is deliberately still tenant-agnostic even in this scenario —
roles are composed per subject, not per tenant; a multi-tenant project layers its own
tenant-scoping table on top if a permission itself needs to vary by tenant.

### Optional: an ArchUnit rule for required parameters

Because nothing in the library enforces this, some multi-tenant projects add their own
ArchUnit rule requiring every `@Repository`/`@RestController` method that touches
tenant-scoped data to take (or derive) a `TenantId` — the same "structural guarantee,
not just a convention" approach `platform-security`'s own `PlatformSecurityArchRules`
test fixture (`jwtStaysAtTheEdge`, `noRawPreAuthorize`) uses internally. That rule, if
you want one, lives in your project, not here.

## Try it

```bash
./gradlew :examples:multi-tenant:bootRun
# then, with a locally minted token per tenant (see LocalTokenMinter):
curl -H "Authorization: Bearer $ACME_TOKEN"   http://localhost:8080/api/v1/notes
curl -H "Authorization: Bearer $GLOBEX_TOKEN" http://localhost:8080/api/v1/notes
```

`MultiTenantApplicationTest` asserts the disjoint-results property directly: the acme
caller's response contains acme's notes and never globex's, and vice versa.

## Next steps

- [Tour the two example apps](tutorial/example-apps.md): single-tenant and multi-tenant
  side by side.
- [Add metrics, traces, log context](guides/observability.md#the-request-context-mdc-filter):
  add a `tenant` key to every log line.
- [Choose an authentication edge](guides/authentication.md#principaldirectory--you-implement-this):
  the `PrincipalDirectory` that sets the tenant attribute.
