# Replace an auto-configured bean

Almost every bean spring-platform registers is `@ConditionalOnMissingBean`, so your own
bean replaces the library's. This page is the single place that lists every override
point across all four modules, and the beans that are deliberately **not** overridable.

On this page you'll learn when a bean backs off by type and when by name, find the bean
to replace, and follow three worked examples.

## The rule

- Most beans back off if **any** bean of the same type exists in your context
  (`@ConditionalOnMissingBean` with no arguments) — define your own bean of that type
  and the library's default simply never registers.
- A handful of beans back off only if a bean **of that exact name** exists
  (`@ConditionalOnMissingBean(name = [...])`). This happens whenever the bean's type is
  shared across modules or is meant to coexist with others of the same type:
    - `jakarta.servlet.Filter`: platform-web's `idempotencyKeyFilter` and
      platform-observability's `requestContextMdcFilter` are both typed `Filter`;
    - `RequestContextContributor`: multiple are meant to coexist;
    - Micrometer's `MeterFilter`: platform-observability's `platformCommonTags` and
      `httpServerRequestsSloCustomizer` are both typed `MeterFilter`, and both must
      apply.

> [!IMPORTANT]
> Match the bean's exact method name if you need to replace one of these. Type-scoping
> there would mean whichever bean happens to sort first alphabetically silently prevents
> the other from ever registering — the normal case for a real consumer using both
> modules together.

## Override table

| Bean | Module | Scope | Replace to... |
| --- | --- | --- | --- |
| `problems` (`Problems`) | web | type | Change every rendered error's shape globally. |
| `problemDetailLocalizer` (`ProblemDetailLocalizer`) | web | type | Translate `detail` into the caller's language (the default keeps English). |
| `frameworkExceptionHandler` | web | type | Replace all exception-handling tiers. |
| `platformJacksonCustomizer` | web | **name** | Change Jackson defaults (null-inclusion, date format, tolerant reader). |
| `platformMoneyJacksonModule` | web | **name** | Change how `Money` reads and writes as JSON. |
| `appPrincipalArgumentResolver` | web | type | Change how `AppPrincipal` is resolved as a controller argument. |
| `jdbcIdempotencyStore` (`IdempotencyStore`) | web | type, `@ConditionalOnBean(JdbcTemplate::class)` | Swap the idempotency backing store (e.g. Redis). |
| `idempotencyKeyFilter` | web | **name**, plus `@ConditionalOnBean(IdempotencyStore::class)`, `platform.web.idempotency.enabled` and a servlet web application | Replace the whole idempotency filter. |
| `platformWebSchemaInitializer` | web | type, `@ConditionalOnClass(Flyway::class)` + `@ConditionalOnBean(DataSource::class)` | Take over platform-web's schema management entirely. |
| `servletApplicationGuard` | security | **not conditional** | Cannot be replaced: platform-security secures servlet applications only, so it refuses to start a reactive one. |
| `edgeConfigurationGuard` | security | type (but see below) | Cannot be usefully replaced: the class is final and its constructor runs the check. |
| `jdbcRoleAuthorityReader` (`RoleAuthorityReader`) | security | type | Read `role_permissions` from somewhere other than JDBC. |
| `permissionRegistry` | security | type | Replace the boot-time authority-catalogue check. |
| `problemDetailAuthEntryPoint` (`AuthenticationEntryPoint`) | security | type | Change the 401 body shape. |
| `problemDetailAccessDeniedHandler` (`AccessDeniedHandler`) | security | type | Change the 403 body shape. |
| `apiChain` / `managementChain` (`SecurityFilterChain`) | security | **not conditional** — always registered | Add your own `SecurityFilterChain` bean at a different `@Order` slot and a narrower `securityMatcher`; you cannot suppress the built-in chains without excluding `SecurityConfiguration`. |
| `platformSecuritySchemaInitializer` | security | type, `@ConditionalOnClass(Flyway::class)` + `@ConditionalOnBean(DataSource::class)` | Take over platform-security's schema management entirely. |
| `clock` (`Clock`) | observability | type, `@ConditionalOnMissingBean(Clock::class)` | Supply a fixed/mutable clock for tests, or a custom `Clock` implementation. |
| `platformCommonTags` (`MeterFilter`) | observability | **name** | Change or add common metric tags. |
| `httpServerRequestsSloCustomizer` (`MeterFilter`) | observability | **name** | Change the HTTP SLO histogram buckets. |
| `observedAspect` | observability | type, `@ConditionalOnClass` (AspectJ) | Replace `@Observed` handling. |
| `principalRequestContextContributor` | observability | **name** | Replace (not just add to) the default MDC contributor. |
| `requestContextMdcFilter` | observability | **name** | Replace the whole MDC filter. |

## Beans that are not `@ConditionalOnMissingBean`

These are registered unconditionally (subject only to their module's activation
conditions). Defining a bean of the same type does not back them off; defining one with
the same **name** is a `BeanDefinitionOverrideException` unless you enable
`spring.main.allow-bean-definition-overriding`.

| Bean | Module | Why it is unconditional |
| --- | --- | --- |
| `appPrincipalWebMvcConfigurer` (`WebMvcConfigurer`) | web | Deliberately additive — it only registers whatever `AppPrincipalArgumentResolver` bean exists, so override the resolver, not the configurer. |
| `apiChain`, `managementChain` (`SecurityFilterChain`) | security | The two chains are the security contract; add a chain at another `@Order`, or exclude `SecurityConfiguration`. |
| `webSchemaOrdering`, `securitySchemaOrdering` (`BeanFactoryPostProcessor`) | web, security | Static ordering post-processors; nothing to customise. |
| `jwtDecoder`, `bearerTokenResolver`, `principalConverter`, and `localTokenMinter` (local edge only) | security | Registered by whichever edge `@Configuration` `platform.security.edge` selects. To change them, select a different edge or exclude that edge configuration and supply all of its beans yourself. |


## Worked example: swapping the idempotency store

A production deployment without a relational database (one already standardized on
Redis, say) swaps `IdempotencyStore` for a Redis-backed implementation using `SETNX`
for the same atomic claim. The interface contract, and everything downstream of it in
`IdempotencyKeyFilter`, is identical either way, so no code outside your own
`@Bean` method changes.

`examples/single-tenant`'s
[`InMemoryIdempotencyStore`](../../examples/single-tenant/src/main/kotlin/hu/gergoimre/platform/examples/singletenant/InMemoryIdempotencyStore.kt)
is the same shape at the smallest scale that still satisfies the atomic-claim contract —
read it for the exact `begin`/`complete`/`release` semantics a real (Redis or otherwise)
implementation needs to preserve:

<!-- include: examples/single-tenant/src/main/kotlin/hu/gergoimre/platform/examples/singletenant/InMemoryIdempotencyStore.kt -->
```kotlin
package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.web.idempotency.IdempotencyBeginResult
import hu.gergoimre.platform.web.idempotency.IdempotencyScope
import hu.gergoimre.platform.web.idempotency.IdempotencyStore
import hu.gergoimre.platform.web.idempotency.StoredResponse
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * The smallest compiling `IdempotencyStore` that satisfies the atomic-claim contract -
 * see docs/guides/overriding-beans.md. A production deployment without a relational
 * database (one already standardized on Redis, say) would swap this for a Redis-backed
 * implementation using `SETNX` for the same atomic claim - the interface contract, and
 * everything downstream of it in `IdempotencyKeyFilter`, is identical either way. Not
 * wired into this app (it keeps the JDBC-backed default so its own idempotency tests
 * exercise the real schema); this class exists to be read and unit-tested.
 */
class InMemoryIdempotencyStore : IdempotencyStore {
    private val entries = ConcurrentHashMap<IdempotencyScope, Entry>()

    override fun begin(
        scope: IdempotencyScope,
        requestHash: String,
        now: Instant,
        ttl: Duration,
    ): IdempotencyBeginResult {
        entries.computeIfPresent(scope) { _, existing -> if (existing.expiresAt <= now) null else existing }
        val claimed = entries.putIfAbsent(scope, Entry(requestHash, now.plus(ttl)))
        return when {
            claimed == null -> IdempotencyBeginResult.Began
            claimed.response == null -> IdempotencyBeginResult.InProgress
            else -> IdempotencyBeginResult.Completed(claimed.requestHash, claimed.response)
        }
    }

    override fun complete(
        scope: IdempotencyScope,
        response: StoredResponse,
        now: Instant,
    ) {
        entries.computeIfPresent(scope) { _, existing -> existing.copy(response = response) }
    }

    override fun release(scope: IdempotencyScope) {
        entries.remove(scope)
    }

    private data class Entry(
        val requestHash: String,
        val expiresAt: Instant,
        val response: StoredResponse? = null,
    )
}
```

`InMemoryIdempotencyStore` above is deliberately **not** wired into
`examples/single-tenant` as the active bean — the app keeps the JDBC-backed default so
its own idempotency tests exercise the real schema.

To make a store like this the one platform-web actually uses, register it as an
`IdempotencyStore` bean in your own `@Configuration` class: a single
`@Bean fun idempotencyStore(): IdempotencyStore = InMemoryIdempotencyStore()` method.
Because `jdbcIdempotencyStore` is `@ConditionalOnMissingBean(IdempotencyStore::class)`,
your bean wins and platform-web's JDBC implementation never registers — the filter
itself is unchanged; it depends only on the `IdempotencyStore` interface. See
[`InMemoryIdempotencyStoreTest`](../../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/InMemoryIdempotencyStoreTest.kt)
for a unit test of the contract itself, with no Spring context needed.

## Worked example: a custom 403 body

The real override from `examples/single-tenant`, active for the whole app —
[`CustomAccessDeniedConfigurationTest`](../../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/CustomAccessDeniedConfigurationTest.kt)
asserts the resulting `supportUrl` property is actually on the wire.

> [!WARNING]
> **This bean only affects a denial raised at the filter-chain level.** A
> `@HasAuthority` (method security) denial, like `OrdersController`'s, is an
> `AccessDeniedException` thrown inside the controller call and rendered by
> [`FrameworkExceptionHandler.onDenied()`](errors-and-problems.md) instead, which this
> override does not touch.

The override:

<!-- include: examples/single-tenant/src/main/kotlin/hu/gergoimre/platform/examples/singletenant/CustomAccessDeniedConfiguration.kt -->
```kotlin
package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.web.error.FrameworkError
import hu.gergoimre.platform.web.error.ProblemResponses
import hu.gergoimre.platform.web.error.Problems
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.web.access.AccessDeniedHandler
import tools.jackson.databind.json.JsonMapper

/**
 * Demonstrates overriding a platform-security bean - see
 * docs/guides/overriding-beans.md. Adds a `supportUrl` property to a 403 raised at the
 * filter-chain level, reusing the injected [Problems] bean so the rest of the shape
 * (code/traceId/timestamp) stays identical to the library's own default.
 *
 * Does NOT affect a `@HasAuthority` (method security) denial - that is an
 * AccessDeniedException thrown inside the controller call, rendered by
 * `FrameworkExceptionHandler.onDenied()` instead. See
 * `CustomAccessDeniedConfigurationTest` for a direct test of this bean, and
 * `OrdersControllerTest`'s `a caller without the charge authority is forbidden` for the
 * method-security path this override does not touch.
 */
@Configuration
class CustomAccessDeniedConfiguration {
    @Bean
    fun problemDetailAccessDeniedHandler(
        problems: Problems,
        objectMapper: JsonMapper,
    ): AccessDeniedHandler =
        AccessDeniedHandler { request, response, _ ->
            val body =
                problems.of(
                    FrameworkError.FORBIDDEN,
                    request.locale,
                    properties = mapOf("supportUrl" to "https://support.example.com"),
                )
            ProblemResponses.write(response, body, objectMapper)
        }
}
```

Reuse the injected `Problems` bean so your override still produces the same `code`/
`traceId`/`timestamp` shape as every other error in the application.

## Worked example: adding an MDC key without losing the default

Don't override `requestContextMdcFilter` for this — register an *additional*
`RequestContextContributor` bean instead (any name); it's collected alongside the
library's default automatically. The real contributor from
[`examples/multi-tenant`](../../examples/multi-tenant), the tenancy extension seam from
[`docs/tenancy.md`](../tenancy.md) applied for real, unit-tested in
[`TenantRequestContextContributorTest`](../../examples/multi-tenant/src/test/kotlin/hu/gergoimre/platform/examples/multitenant/TenantRequestContextContributorTest.kt):

<!-- include: examples/multi-tenant/src/main/kotlin/hu/gergoimre/platform/examples/multitenant/TenantRequestContextContributor.kt -->
```kotlin
package hu.gergoimre.platform.examples.multitenant

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.observability.logging.RequestContextContributor
import jakarta.servlet.http.HttpServletRequest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.core.context.SecurityContextHolder

/**
 * The tenancy extension seam from docs/tenancy.md, applied for real: adds a `tenant`
 * MDC key so every log line during a request is attributable to a tenant, without
 * platform-observability ever knowing tenants exist.
 */
class TenantRequestContextContributor : RequestContextContributor {
    override fun contribute(request: HttpServletRequest): Map<String, String> {
        val principal = SecurityContextHolder.getContext().authentication?.principal as? AppPrincipal
        return principal?.let { mapOf("tenant" to it.tenantId.value) }.orEmpty()
    }
}

@Configuration
class TenantContextConfiguration {
    @Bean
    fun tenantRequestContextContributor(): RequestContextContributor = TenantRequestContextContributor()
}
```

See [Observability](observability.md#the-request-context-mdc-filter).

## Gotchas

- Overriding a `@ConfigurationProperties`-backed nested aggregate (e.g.
  `PlatformSecurityProperties.Cors`) on an already-constructed `@Bean @Primary` override
  throws `IllegalStateException: No setter found for property` if any environment key
  exists under that nested prefix — set nested values directly in the constructor call
  in your override, not via `@TestPropertySource`, if you're testing this pattern.
- A bean you override must still satisfy every downstream `@ConditionalOnBean`/
  `@AutoConfigureAfter` relationship the library expects — e.g. replacing `IdempotencyStore`
  doesn't change that `idempotencyKeyFilter` still requires one to exist.

## Next steps

- [Extend and tune](../advanced.md): the extension points and a custom authentication
  edge.
- [Configuration reference](../reference/configuration.md): change behaviour with a
  property before replacing a bean.
- [API reference](../reference/api.md): the contract each replaceable type must keep.
