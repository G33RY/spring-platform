# 13. Library reference

**Step 13 of 14.** This page sets up nothing new: it lists the spring-platform API that the code from the earlier pages relies on.

Facts verified against spring-platform `1.0.0`, published to Maven Central with sources jars. Anything not listed here is not part of the contract; spring-platform's `docs/reference/api.md` and `docs/reference/configuration.md` have the full signatures and every property.

| Artifact | Provides (auto-configured) | Project must supply |
|---|---|---|
| `platform-bom` | One version for the four modules below (constraints only, no dependencies) | `implementation(platform(...))` before the modules |
| `platform-core` | `ErrorType{code, status, message}`, `PlatformException(errorType, message = errorType.message, properties, cause)`, `Permission`, `PrincipalKind`, `AppPrincipal`, `Money` (explicit rounding, `split`, `convert` with `ExchangeRate`, JDBC helpers `setMoney`/`getMoney`), `CurrencyCode`, `Cursor`/`CursorCodec`, `DomainEvent`, `deterministicId(namespace, id)`, `Identifier` | — |
| `platform-web` | `Problems`, `ProblemDetailLocalizer`, `FrameworkExceptionHandler`, Jackson defaults, `AppPrincipal` argument resolver, `Idempotency-Key` filter + `JdbcIdempotencyStore` + `IdempotencyKeyPurger`, `ETagSupport`, `MoneyJacksonModule` (`Money` as `{"amount":"…","currency":"…"}`); props `platform.web.idempotency.enabled\|ttl\|max-body-size\|purge.*`, `platform.web.json.money.enabled` | `platform.web.schema.management` |
| `platform-security` | `@HasAuthority`, `PermissionSet`, `PermissionRegistry`, JDBC role reader, API chain (default-deny; `api.path-patterns`/`api.public-paths`) + management chain, `SameOriginFilter`, RFC 9457 CORS rejection, edges `cloudflare\|oidc\|composite\|local`, `LocalTokenMinter` bean (local edge), RFC 9457 401/403; props `platform.security.edge\|access.*\|google.*\|cors.*\|csrf.same-origin\|api.*\|local.*\|management.permitted-endpoints` | `PrincipalDirectory` bean, ≥1 `PermissionSet`, `platform.security.edge`, `platform.security.schema.management` |
| `platform-observability` | `Clock` bean (`platform.clock.zone`, default UTC), common tags (`platform.environment`), HTTP SLO buckets, `ObservedAspect` (needs AspectJ), MDC filter with `RequestContextContributor`s; testFixtures `MutableClock` | OTLP endpoint config |

| Type | Signature |
|---|---|
| `PrincipalDirectory` | `findHumanByEmail(email): AppPrincipal?`, `findServiceClient(clientId): AppPrincipal?`; `null` → 401 |
| `LocalTokenMinter` | `mintForHuman(email, ttl = 1h)`, `mintForService(clientId, ttl = 1h)`; issuer/audience from `platform.security.local.issuer\|audience`; signed with a new in-memory key on each start, so dev tokens die on restart |
| `ETagSupport` | `toETag(version)`, `requireIfMatch(request, currentVersion, required = false)`: 409 `web.etag.version_mismatch` when stale, 428 `web.etag.if_match_required` when `required` and absent |
| `CursorCodec` | `CursorCodec(currentKey: ByteArray, previousKeys: List<ByteArray> = emptyList())`, every key at least 32 bytes; `encode(map): Cursor`, `decode(cursor): Map`; a bad cursor is 400 `paging.invalid_cursor` |
| `MoneyJacksonModule` | reads an amount that is a plain decimal of at most 18 digits before the point and 8 after, or answers 400 `request.malformed` |
| `Idempotency-Key` filter | deduplicates only signed-in callers; keys are scoped by the caller as `kind:subject` and the endpoint |
| composite edge | a Google identity token must carry `email_verified: true` |
| `MutableClock` | `hu.gergoimre.platform.observability.test.MutableClock`: `fixedAt(instant)`, `advance(duration)`, `reset()` |

## Next steps

- [14. Verification](14-verification.md): the steps that prove a generated project works.
- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [API reference](../reference/api.md): every public type's contract.
