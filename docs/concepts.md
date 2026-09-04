# Concepts

The mental model behind spring-platform — every core term defined once, in one place.
If a guide page uses a term you don't recognize, it's defined here.

## The four modules

| Module | Depends on | Spring? | What it gives you |
| --- | --- | --- | --- |
| **platform-core** | nothing | no | The shared contracts every other module builds on: `ErrorType`, `PlatformException`, `Permission`/`PrincipalKind`/`AppPrincipal`, `Money`, `Cursor`, `DomainEvent`, `deterministicId`, `Identifier`. |
| **platform-web** | platform-core | yes | RFC 9457 errors, Jackson defaults, the `AppPrincipal` argument resolver, the Idempotency-Key filter, ETag support, schema management for its own table. |
| **platform-security** | platform-core, platform-web | yes | Authentication (the edge), authorization (`@HasAuthority`, `PermissionRegistry`), the API and management filter chains, schema management for its own tables. |
| **platform-observability** | platform-core | yes | The `Clock` bean, metric tags, SLO buckets, `ObservedAspect`, the MDC request-context filter. |

Depend on exactly the modules you need — `platform-core` alone is enough for a
non-Spring batch job; a worker with no HTTP surface skips `platform-web`/`platform-security`
entirely. See [`docs/reference/api.md`](reference/api.md) for the full dependency matrix
and [the design ADR](adr/0001-design.md) for why the split exists.

## Request lifecycle

```mermaid
sequenceDiagram
    participant Client
    participant Chain as platform-security filter chain
    participant Edge
    participant Directory as PrincipalDirectory (yours)
    participant MDC as MDC filter (platform-observability)
    participant Idem as Idempotency filter (platform-web)
    participant Controller
    participant ExceptionHandler as FrameworkExceptionHandler

    Client->>Chain: HTTP request
    Chain->>Edge: verify token (edge-specific: Cloudflare/OIDC/local)
    Edge->>Directory: findHumanByEmail / findServiceClient
    Directory-->>Edge: AppPrincipal or null
    alt not authenticated / not provisioned
        Edge-->>Client: 401
    end
    Edge->>MDC: authenticated request, AppPrincipal on SecurityContext
    Note over MDC,Idem: both are plain Filter beans with no @Order - their relative order is unspecified
    MDC->>MDC: stamp principal.subject (+ any custom contributors) onto MDC
    MDC->>Idem: (only if Idempotency-Key present or required)
    Idem->>Controller: proceed (or 400/409/422/replay)
    alt @HasAuthority check fails
        Controller-->>Client: 403
    end
    Controller-->>Client: 200 + body
    Controller--)ExceptionHandler: any exception thrown
    ExceptionHandler-->>Client: RFC 9457 ProblemDetail (4xx/5xx)
    MDC->>MDC: clear stamped keys (finally)
```

## Core terms

**`AppPrincipal`** — the one type every layer downstream of authentication depends on:
`subject` (an opaque id), `kind` (`HUMAN`/`SERVICE`), `authorities` (a flat set of
strings), and `attributes` (an opaque `Map<String, String>` for anything
project-specific). Defined in `platform-core`, with no Spring dependency. See
[Authentication](guides/authentication.md).

**Edge** — the piece that turns a bearer token into a verified `Jwt`: Cloudflare Access,
generic OIDC, local dev, or a composite of Cloudflare Access and a Google identity token.
Selected by `platform.security.edge`; everything downstream of the edge is edge-agnostic.
See [Authentication](guides/authentication.md).

**`PrincipalDirectory`** — the interface *you* implement to turn a verified claim
(an email, a service client id) into an `AppPrincipal`. The library never looks
permissions up itself.

**`ErrorType` / `PlatformException`** — the shared error contract. Any module (or your
own code) throws a `PlatformException` carrying an `ErrorType`; `platform-web`'s
`FrameworkExceptionHandler` renders it as an RFC 9457 `ProblemDetail` without needing to
know the specific error's name. See [Errors and Problems](guides/errors-and-problems.md).

**`Permission` / `PermissionSet` / `@HasAuthority`** — your app declares a typed
`Permission` enum and exposes it as a `PermissionSet` bean; `@HasAuthority("...")` on a
controller method checks a caller's authorities against it, and
`PermissionRegistry` checks at boot that every authority referenced by a
`@HasAuthority` value or a `role_permissions` row is declared in the `PermissionSet` (the
reverse — a declared permission nobody uses — is deliberately not an error). See [Authorization](guides/authorization.md).

**Idempotency scope** — the triple `(Idempotency-Key header, caller subject, resolved
endpoint)` that identifies one dedupe "slot." See [Idempotency](guides/idempotency.md).

**Clock discipline** — no module ever calls `Instant.now()` or an equivalent static
"now." Every timestamp comes from an injected `java.time.Clock`, enforced by two
independent gates (detekt + ArchUnit) proven to agree. See
[Clock discipline](guides/clock.md).

**Tenant-agnostic** — no module has a `tenantId` field or type anywhere. `AppPrincipal.attributes`
and `RequestContextContributor` are the extension seams a multi-tenant *project* (not
this library) builds its own tenant concept on top of. See [`docs/tenancy.md`](tenancy.md).

**Schema management** — `platform-web` and `platform-security` each own and run their
own embedded Flyway instance for their own table(s), entirely independent of your
application's own migrations. `none` / `validate` (default) / `migrate`. See
[Schema migrations](guides/schema-migrations.md).

## Where to go next

- Never used this library? [Getting started](getting-started.md).
- Know what you're looking for? The [README's feature map](../README.md#feature-map)
  links every feature to its guide.
- Need the exact property/type/default for something? [`docs/reference/configuration.md`](reference/configuration.md).
- Something broke and you have an exact error message? [Troubleshooting](troubleshooting.md).
