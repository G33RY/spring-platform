# Add metrics, traces, log context

Module: `platform-observability` (metric tags, SLO buckets, `ObservedAspect`, the MDC
request-context filter). Clock discipline is covered separately in
[Clock discipline](clock.md).

Consistent tags, SLO buckets and a correlation id on every log line let a dashboard
answer what you'd otherwise grep three services for. This module wires all three, each
overridable on its own with `@ConditionalOnMissingBean`.

On this page you'll tag metrics by environment, get SLO buckets on HTTP timings, time a
method with `@Observed`, add keys to the log context, and set trace sampling.

## Common metric tags

```kotlin
@Bean
@ConditionalOnMissingBean(name = ["platformCommonTags"])
fun platformCommonTags(properties: PlatformProperties): MeterFilter =
    MeterFilter.commonTags(listOf(Tag.of("environment", properties.environment)))
```

One tag, `environment`, applied to **every** meter on the registry — value from
`platform.environment` (default `local`). Set it per deployment:

```yaml
platform:
  environment: production
```

> [!NOTE]
> An `application` tag also appears on your metrics, paired with
> `spring.application.name` — that one comes from Spring Boot Actuator's own default
> metrics configuration, not from this module.

## HTTP SLO histogram buckets

```kotlin
private val HTTP_SLO_BUCKETS = listOf(Duration.ofMillis(100), Duration.ofMillis(500), Duration.ofSeconds(2))
```

Applied only to the `http.server.requests` meter: `percentilesHistogram(true)` plus
these three service-level-objective boundaries (100ms / 500ms / 2s), merged onto
(not replacing) whatever `DistributionStatisticConfig` Boot's own
`management.metrics.distribution.*` properties already set. Not configurable via a
property — the three boundaries are fixed constants; override the `httpServerRequestsSloCustomizer`
bean if you need different ones.

## `ObservedAspect`

```kotlin
@Bean
@ConditionalOnMissingBean
@ConditionalOnClass(name = ["org.aspectj.lang.ProceedingJoinPoint"])
fun observedAspect(registry: ObservationRegistry): ObservedAspect = ObservedAspect(registry)
```

Enables Micrometer's `@Observed` annotation. The real usage from
[`examples/single-tenant`](../../examples/single-tenant), verified by
`OrdersControllerTest`'s `a charge is observed as an orders_charge timer` (it asserts a
real `orders.charge` `Timer` shows up on the app's `MeterRegistry` after calling the
endpoint):

<!-- include: examples/single-tenant/src/main/kotlin/hu/gergoimre/platform/examples/singletenant/OrdersController.kt#L27-L31 -->
```kotlin
    @PostMapping("/orders/{id}/charge")
    @HasAuthority("app:orders:charge")
    @RequiresIdempotencyKey
    @Observed(name = "orders.charge", contextualName = "charging-order")
    fun charge(
```

> [!IMPORTANT]
> **Requires AspectJ weaving** — add `spring-boot-starter-aspectj` (or `aspectjweaver`)
> to your application. Without it, this bean simply never registers (no error).

`platform-observability` itself only depends on AspectJ `compileOnly`, so it is not
pulled in transitively. This is exactly why `examples/single-tenant`'s own
`build.gradle.kts` adds `libs.spring.boot.starter.aspectj` explicitly.

## The request-context MDC filter

```kotlin
fun interface RequestContextContributor {
    fun contribute(request: HttpServletRequest): Map<String, String>
}
```

The default `PrincipalRequestContextContributor` adds one key,
`principal.subject`, when an `AppPrincipal` is authenticated — nothing otherwise.
`RequestContextMdcFilter` applies **every** `RequestContextContributor` bean in the
context, in order, and stamps their combined keys onto the SLF4J MDC for the duration of
the request.

> [!WARNING]
> `principal.subject` is usually the caller's email address, so every log line of a
> signed-in request carries personal data, even though `AppPrincipal.toString()` masks
> it.

If your logs must not hold it, replace the default contributor with a bean of the same
name, for example one that adds nothing:

```kotlin
// Illustrative
@Bean
fun principalRequestContextContributor() = RequestContextContributor { emptyMap() }
```

To add keys, register contributors of your own. The real contributor from [`examples/multi-tenant`](../../examples/multi-tenant),
unit-tested in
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

This is exactly the seam a multi-tenant project uses to add a `tenant` MDC key — see
[`docs/tenancy.md`](../tenancy.md) — with `platform-observability` never knowing tenants
exist. Register any number of additional contributors; Spring collects every bean of
that type into the filter's `List<RequestContextContributor>` constructor argument with
no extra wiring.

`traceId`/`spanId` are assumed already on the MDC by the time this filter runs (Spring
Boot's own tracing-aware logging support sets those) — this filter adds everything else.

## Configuration

| Property | Type | Default | Effect |
| --- | --- | --- | --- |
| `platform.environment` | `String` | `local` | The `environment` common metric tag. |
| `platform.clock.zone` | `ZoneId` | `UTC` | Zone of the `Clock` bean. See [Clock discipline](clock.md). |

No property governs the SLO buckets, `ObservedAspect`, or the MDC filter — override the
relevant bean if you need different behavior.

## Behaviour under failure

- **MDC keys are always cleared**, in a `finally` block, whether the request succeeds or
  the downstream chain throws — a leaked MDC entry on a pooled thread would otherwise
  attribute one request's log lines to the next request that thread serves (a debugging
  problem, and — if a contributor adds anything personally identifying — a privacy
  incident).
- Only the keys *this filter itself added* are removed — an MDC entry that existed
  before the filter ran (tracing keys, anything set upstream) is left untouched.
- `PrincipalRequestContextContributor` contributes nothing (not an error, not a
  placeholder value) when there's no authenticated `AppPrincipal`, or when the
  authenticated principal isn't an `AppPrincipal`.

## Tracing and sampling

Traces export at 100% from the application (`management.tracing.sampling.probability: 1.0`)
— tail sampling (every error and every slow request kept, a sample of the rest) happens
at your OTLP collector, not in application code. Head-sampling in the application would
drop a trace before the collector ever saw it, defeating "keep every error."

This is **configuration only** — no code in `platform-observability` performs sampling;
point your OTLP exporter at a collector with tail sampling configured. A deployment
without a tail-sampling collector should set a lower head-sampling probability (e.g.
`0.1`) and accept the trade-off.

## Testing it

```kotlin
@Test
fun `an additional contributor is applied alongside the default`() {
    contextRunner.withUserConfiguration(ExtraContributorConfiguration::class.java).run { context ->
        assertThat(context.getBeansOfType(RequestContextContributor::class.java)).hasSize(2)
    }
}
```

Assert MDC content from inside the downstream filter chain (before the filter's
`finally` clears it), and assert it's gone afterward — see
[`RequestContextMdcFilterTest`](../../platform-observability/src/test/kotlin/hu/gergoimre/platform/observability/logging/RequestContextMdcFilterTest.kt)
for the full pattern, including the exception path.

## Gotchas

- No `@Order`/`FilterRegistrationBean` wraps `requestContextMdcFilter` — its position
  relative to other filters (platform-web's idempotency filter, platform-security's
  chains) follows Spring Boot's default filter registration order unless you configure
  otherwise.
- `jakarta.servlet.Filter` is a type shared across modules (platform-web's
  `idempotencyKeyFilter` is also a `Filter`) — the `@ConditionalOnMissingBean` on
  `requestContextMdcFilter` is name-scoped, not type-scoped, specifically so one
  module's filter doesn't silently prevent the other's from registering. Follow the same
  pattern if you override it.

## Next steps

- [Deploy and operate](../operations.md#monitoring): the metrics and log lines worth
  alerting on.
- [Build a multi-tenant app](../tenancy.md): add a `tenant` key to the log context.
- [Get the time from the Clock](clock.md): the other half of `platform-observability`.
