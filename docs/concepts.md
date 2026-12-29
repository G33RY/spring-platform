# Concepts

The mental model behind spring-platform, with every core term defined once, in one place.
If a guide page uses a term you don't recognize, it's defined here.

## The four modules

| Module | Depends on | Spring? | What it gives you |
| --- | --- | --- | --- |
| **platform-core** | nothing | no | The shared contracts every other module builds on: `ErrorType`, `PlatformException`, `Permission`/`PrincipalKind`/`AppPrincipal`, `Money`, `Cursor`, `DomainEvent`, `deterministicId`, `Identifier`. |
| **platform-web** | platform-core | yes | RFC 9457 errors, Jackson defaults, the `AppPrincipal` argument resolver, the Idempotency-Key filter, ETag support, schema management for its own table. |
| **platform-security** | platform-core, platform-web | yes | Authentication (the edge), authorization (`@HasAuthority`, `PermissionRegistry`), the API and management filter chains, schema management for its own tables. |
| **platform-observability** | platform-core | yes | The `Clock` bean, metric tags, SLO buckets, `ObservedAspect`, the MDC request-context filter. |

> [!TIP]
> Depend on exactly the modules you need. `platform-core` alone is enough for a
> non-Spring batch job, and a worker with no HTTP surface skips
> `platform-web`/`platform-security` entirely.

See [the module dependency matrix](reference/api.md#module-dependency-matrix) for every module's dependencies, and
[the design ADR](adr/0001-design.md) for why the split exists.

## What happens to a request

A request passes five questions in turn. Each diagram below answers one of them.

### 1. Who is calling?

```mermaid
sequenceDiagram
    participant Client
    participant Edge as Security edge
    participant Directory as PrincipalDirectory (yours)

    Client->>Edge: HTTP request with a token
    Edge->>Edge: verify token (Cloudflare / OIDC / local)
    Edge->>Directory: findHumanByEmail / findServiceClient
    Directory-->>Edge: AppPrincipal or null
    alt not authenticated / not provisioned
        Edge-->>Client: 401
    end
```

The `AppPrincipal` is put on the `SecurityContext` for the rest of the request.

### 2. What is logged with the request?

```mermaid
sequenceDiagram
    participant Chain as Security filter chain
    participant MDC as MDC filter (platform-observability)
    participant Next as Next filter

    Chain->>MDC: authenticated request
    MDC->>MDC: stamp principal.subject (+ any custom contributors) onto MDC
    MDC->>Next: proceed
    Next-->>MDC: response
    MDC->>MDC: clear stamped keys (finally)
```

### 3. Has this already run?

```mermaid
sequenceDiagram
    participant Prev as Previous filter
    participant Idem as Idempotency filter (platform-web)
    participant Controller

    Prev->>Idem: request (only if Idempotency-Key present or required)
    alt rejected or seen before
        Idem-->>Prev: 400 / 409 / 422, or the stored response replayed
    else first time
        Idem->>Controller: proceed
    end
```

> [!NOTE]
> The MDC filter and the idempotency filter are both plain `Filter` beans with no
> `@Order`, so their relative order is unspecified. Don't rely on one running before the
> other.

### 4. May they do this?

```mermaid
sequenceDiagram
    participant Client
    participant Check as @HasAuthority check
    participant Controller

    Client->>Check: call a controller method
    alt @HasAuthority check fails
        Check-->>Client: 403
    else allowed
        Check->>Controller: run the method
        Controller-->>Client: 200 + body
    end
```

### 5. What does a failure look like?

```mermaid
sequenceDiagram
    participant Controller
    participant Handler as FrameworkExceptionHandler
    participant Client

    Controller--)Handler: any exception thrown
    Handler-->>Client: RFC 9457 ProblemDetail (4xx/5xx)
```

For a real error body, see
[What the client receives](guides/errors-and-problems.md#what-the-client-receives).

## Core terms

| Term | What it is | You… |
| --- | --- | --- |
| **`AppPrincipal`** | The one type every layer after authentication depends on: `subject` (an opaque id), `kind` (`HUMAN`/`SERVICE`), `authorities` (a flat set of strings), and `attributes` (an opaque `Map<String, String>` for anything project-specific). Defined in `platform-core`, with no Spring dependency. | take it as a controller parameter. See [Authentication](guides/authentication.md). |
| **Edge** | The piece that turns a bearer token into a verified `Jwt`: Cloudflare Access, generic OIDC, local dev, or a composite of Cloudflare Access and a Google identity token. Everything after the edge is edge-agnostic. | pick one with `platform.security.edge`. See [Authentication](guides/authentication.md). |
| **`PrincipalDirectory`** | The interface that turns a verified claim (an email, a service client id) into an `AppPrincipal`. The library never looks permissions up itself. | implement it. |
| **`ErrorType` / `PlatformException`** | The shared error contract. Any module, or your own code, throws a `PlatformException` carrying an `ErrorType`. `platform-web`'s `FrameworkExceptionHandler` renders it as an RFC 9457 `ProblemDetail` without needing to know the specific error's name. | throw it. See [Errors and Problems](guides/errors-and-problems.md). |
| **`Permission` / `PermissionSet` / `@HasAuthority`** | `@HasAuthority("...")` on a controller method checks a caller's authorities. `PermissionRegistry` checks at boot that every authority used by a `@HasAuthority` value or a `role_permissions` row is declared in the `PermissionSet`. The reverse, a declared permission nobody uses, is deliberately not an error. | declare a typed `Permission` enum and expose it as a `PermissionSet` bean. See [Authorization](guides/authorization.md). |
| **Idempotency scope** | The triple `(Idempotency-Key header, caller subject, resolved endpoint)` that identifies one dedupe "slot". | send an `Idempotency-Key` on retryable calls. See [Idempotency](guides/idempotency.md). |
| **Clock discipline** | No module ever calls `Instant.now()` or an equivalent static "now". Every timestamp comes from an injected `java.time.Clock`, enforced by two independent gates (detekt + ArchUnit) proven to agree. | inject the `Clock` bean. See [Clock discipline](guides/clock.md). |
| **Tenant-agnostic** | No module has a `tenantId` field or type anywhere. `AppPrincipal.attributes` and `RequestContextContributor` are the extension seams a multi-tenant *project* (not this library) builds its own tenant concept on. | build tenancy in your project. See [`docs/tenancy.md`](tenancy.md). |
| **Schema management** | `platform-web` and `platform-security` each own and run their own embedded Flyway instance for their own table(s), entirely independent of your application's own migrations. | choose `none` / `validate` (default) / `migrate`. See [Schema migrations](guides/schema-migrations.md). |

> [!WARNING]
> The library authenticates a caller only if your `PrincipalDirectory` knows them. A
> verified token for someone it returns `null` for still gets a 401, the same answer as
> a bad token.

## Next steps

- [Build your first endpoint](getting-started.md): put these pieces together in a running
  app.
- [README feature map](../README.md#feature-map): find the guide for the feature you need.
- [Configuration reference](reference/configuration.md): the exact property, type and
  default for anything above.
- [Troubleshooting](troubleshooting.md): look up an exact error message.
