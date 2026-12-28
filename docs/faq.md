# FAQ

## Why isn't there a `tenantId` field on `AppPrincipal`?

Because tenancy genuinely varies project to project — single-tenant, multi-tenant by
customer, multi-tenant by customer *and* region, or not called "tenant" at all
(workspace, account, org). A `tenantId` field a majority of consumers leave null is
worse than no field, and it commits the library to one shape of tenancy. `AppPrincipal.attributes`
is the escape hatch: a multi-tenant project adds `val AppPrincipal.tenantId get() =
TenantId(requireAttribute("tenant"))` in its own code. See [`docs/tenancy.md`](tenancy.md)
and [the design ADR](adr/0001-design.md#alternatives-considered).

## Is there a BOM to pin all four modules to one version?

Yes: `hu.gergoimre.platform:platform-bom`. All modules are released together with one
version, and importing the BOM once lets you declare each module without one. The BOM
only constrains versions; it adds no dependency, so a project that only needs
`platform-core` and `platform-observability` still never pulls in Spring Security or a
servlet API.

## Why is the currency an enum, not a `String` or `java.util.Currency`?

A `String` currency lets a typo (`"USD "`, `"usd"`, `"UDS"`) sit silently in a database
column until it blows up an equality check or a payment call. An enum makes that a
compile error everywhere except the one place a currency genuinely starts life as text:
a request body or a config value.

`java.util.Currency` itself isn't used directly because it's a JDK type with
JDK-version-dependent contents: the set of known currencies, and which ones are
considered current, changes between JDK releases. `CurrencyCode` pins a specific,
tested, versioned set that ships and evolves with this library instead.

The same principle applies to the amount: a raw `String` amount can carry a typo or a
locale-formatting mistake (`"19,99"`) just as easily as a raw `String` currency can.
`BigDecimal` makes an amount a checked, arithmetic-capable value everywhere except the
one place it genuinely starts life as text — a request body, a config value, a CSV
import. See [Create and compare amounts](guides/money.md).

## Why does `Money` have no `/` operator?

A quotient of money almost never fits in a finite decimal, so it has to be rounded, and
the scale and rounding mode are domain rules (whole forints, `HALF_UP`, for a Hungarian
VAT amount). An operator can't take them as arguments. `div(divisor, scale, rounding)`
and `ratioTo(other, scale, rounding)` can, so they exist and `/` doesn't.

Splitting an
amount into parts that add back up exactly (who gets the leftover cent when splitting
$10 three ways?) is still left to your domain: see [Round, divide and split](guides/money-rounding.md#division-and-ratios).

## Why is idempotency-key cleanup opt-in?

Because a background job that deletes rows is something a deployment should choose to
run, with a retention it chose. The library always evicts a row lazily when its exact
scope is retried; `platform.web.idempotency.purge.enabled=true` adds a scheduled, batched
purge that is safe to run on every replica at once — see
[Idempotency: purging expired keys](guides/idempotency.md#purging-expired-keys).

## Why four security edges instead of one configurable one?

Cloudflare Access, generic OIDC, and local dev genuinely need different token transport
(a custom header vs. `Authorization: Bearer`), different validation (team-domain-scoped
JWKS vs. issuer-uri discovery vs. a committed dev key), and — for Cloudflare — a
different claim shape for service tokens.

Rather than one configurable-to-the-point-of-fragile
edge, each is its own small `@Configuration` class, converging on the same
`Converter<Jwt, AbstractAuthenticationToken>` seam so nothing downstream (controllers,
`@HasAuthority`, services) ever changes based on which edge is active. The fourth,
`composite`, doesn't add a new transport of its own — it routes between the Cloudflare
and a Google-identity-token path for deployments that need both. See
[the design ADR](adr/0001-design.md#the-security-edge-is-a-converter-not-a-decoder-fork)
and [Cloudflare Access + Google mobile](guides/auth-composite.md).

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

## Next steps

- [Design decisions](adr/0001-design.md): the full reasoning behind the libraries'
  shape.
- [Troubleshooting](troubleshooting.md): look up an exact error message.
- [Concepts](concepts.md): every core term, defined once.
