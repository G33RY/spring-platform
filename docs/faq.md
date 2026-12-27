# FAQ

## Why isn't there a `tenantId` field on `AppPrincipal`?

Because tenancy genuinely varies project to project — single-tenant, multi-tenant by
customer, multi-tenant by customer *and* region, or not called "tenant" at all
(workspace, account, org). A `tenantId` field a majority of consumers leave null is
worse than no field, and it commits the library to one shape of tenancy. `AppPrincipal.attributes`
is the escape hatch: a multi-tenant project adds `val AppPrincipal.tenantId get() =
TenantId(requireAttribute("tenant"))` in its own code. See [`docs/tenancy.md`](tenancy.md)
and [the design ADR](adr/0001-design.md#alternatives-considered).

## Why is there no BOM to pin all four modules to one version?

Independent versioning was a deliberate trade-off: a project that only needs
`platform-core` and `platform-observability` never pulls in Spring Security or a
servlet API transitively, and a fix in one module doesn't force a version bump in the
other three. The cost is that your dependency block can grow stale per-module rather
than all at once — accepted in exchange for not forcing a lockstep release train.

## Why does `Money` have no `/` operator?

A quotient of money almost never fits in a finite decimal, so it has to be rounded, and
the scale and rounding mode are domain rules (whole forints, `HALF_UP`, for a Hungarian
VAT amount). An operator can't take them as arguments. `div(divisor, scale, rounding)`
and `ratioTo(other, scale, rounding)` can, so they exist and `/` doesn't. Splitting an
amount into parts that add back up exactly (who gets the leftover cent when splitting
$10 three ways?) is still left to your domain: see [Money](guides/money.md#division-and-ratios).

## Why is idempotency-key cleanup not automatic?

Because the "right" cleanup cadence and batch size vary by deployment (a low-traffic
service can vacuum daily; a high-traffic one might want an hourly, smaller sweep), and a
library-managed background job would need its own scheduling, locking, and failure
handling to do safely across replicas. The library evicts a row lazily whenever its
exact scope is retried — see [Idempotency: purge responsibility](guides/idempotency.md#purge-responsibility)
— and ships the index (`idx_idempotency_expires_at`) your own bulk job needs.

## Why four security edges instead of one configurable one?

Cloudflare Access, generic OIDC, and local dev genuinely need different token transport
(a custom header vs. `Authorization: Bearer`), different validation (team-domain-scoped
JWKS vs. issuer-uri discovery vs. a committed dev key), and — for Cloudflare — a
different claim shape for service tokens. Rather than one configurable-to-the-point-of-fragile
edge, each is its own small `@Configuration` class, converging on the same
`Converter<Jwt, AbstractAuthenticationToken>` seam so nothing downstream (controllers,
`@HasAuthority`, services) ever changes based on which edge is active. The fourth,
`composite`, doesn't add a new transport of its own — it routes between the Cloudflare
and a Google-identity-token path for deployments that need both. See
[the design ADR](adr/0001-design.md#the-security-edge-is-a-converter-not-a-decoder-fork)
and [Authentication](guides/authentication.md#browser-via-cloudflare-access-mobile-via-google-identity-token).

## Why does `PermissionRegistry` not check for a *declared* permission nobody has granted?

Because that's a normal, expected state right after shipping a new feature — roles are
composed in an admin screen after deploy, so a freshly-added permission legitimately has
no role granting it yet. Warning about it would make every feature launch produce a
false-positive boot failure.

## Why doesn't the local edge just skip authentication entirely?

Because "skip authentication in dev" tends to leak into staging or production
eventually, and it means your dev environment never actually exercises the real
authentication code path. `LocalTokenMinter` mints real, signed JWTs through the same
`ClaimsPrincipalConverter`/`BearerTokenResolver`/filter-chain seam production uses —
only the signing key (a committed, worthless dev key) and the absence of a real identity
provider differ. `EdgeConfigurationGuard` and `@Profile("local | test")` are the two
independent layers making sure that dev key never becomes reachable for real.

## Why does `NotProvisionedException` carry a `code` that isn't in the response body?

This is a known inconsistency, not a deliberate design choice — `NotProvisionedException.code`
(`"auth.not_provisioned"`) exists on the exception but `ProblemDetailAuthEntryPoint`
always renders the generic `auth.unauthorized` code for every `AuthenticationException`,
regardless of subtype. If you need to distinguish "bad token" from "valid token, unknown
caller" on the client side, you currently can't from the response body alone — check
server-side logs or your `PrincipalDirectory` directly. See
[Authentication: Gotchas](guides/authentication.md#gotchas).

## Why does `Cursor` have no built-in expiry?

Because "how long should a pagination cursor stay valid" is an API design decision, not
a cryptography one — `CursorCodec` only proves a cursor wasn't tampered with. If your
API wants cursors to expire, embed a timestamp in the encoded values yourself and check
it after `decode`, throwing your own `InvalidCursorException` (or a `PlatformException`
of your own) when it's too old.

## Why is clock discipline enforced two different ways (detekt AND ArchUnit)?

Because they catch different things: detekt's `ForbiddenMethodCall` runs under type
resolution and only covers main sources; the ArchUnit `ClockDisciplineTest` runs against
compiled bytecode and catches anything the type-resolution pass might miss. `GateAlignmentTest`
in `platform-core` proves the two lists agree, so neither gate can silently drift from
the other. See [Clock discipline](guides/clock.md).

## Where do I ask something not answered here?

Check [Troubleshooting](troubleshooting.md) for an exact error message, or the relevant
guide page's own "Gotchas" section — most design-decision questions are already answered
inline, next to the code they explain.
