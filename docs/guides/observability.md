# Observability

Module: `platform-observability` (metric tags, SLO buckets, `ObservedAspect`, the MDC
request-context filter). Clock discipline is covered separately in
[Clock discipline](clock.md).

## Why

Consistent tags, consistent SLO buckets, and a correlation id on every log line are the
difference between "the dashboard already answers this" and "grep the logs by hand
across three services." This module wires all three with `@ConditionalOnMissingBean`
throughout, so you can override any single piece without losing the rest.

## Common metric tags

```kotlin
@Bean
@ConditionalOnMissingBean
fun platformCommonTags(properties: PlatformProperties): MeterRegistryCustomizer<MeterRegistry> =
    MeterRegistryCustomizer { registry -> registry.config().commonTags("environment", properties.environment) }
```

One tag, `environment`, applied to **every** meter on the registry — value from
`platform.environment` (default `local`). Set it per deployment:

```yaml
platform:
  environment: production
```

Note: an `application` tag also appears on your metrics, paired with
`spring.application.name` — that one comes from Spring Boot Actuator's own default
metrics configuration, not from this module.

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

Enables Micrometer's `@Observed` annotation:

```kotlin
@Observed(name = "account.create", contextualName = "creating-account")
fun create(email: String): Account { /* ... */ }
```

**Requires AspectJ weaving** — add `spring-boot-starter-aop` (or `aspectjweaver`) to
your application; `platform-observability` itself only depends on it `compileOnly`, so
it is not pulled in transitively. Without it, this bean simply never registers (no
error).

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
the request:

```kotlin
@Bean
fun tenantContextContributor(): RequestContextContributor =
    RequestContextContributor { request -> mapOf("tenant" to currentTenantId(request)) }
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
| `platform.clock` | `String` | `system` | See [Clock discipline](clock.md). |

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
drop a trace before the collector ever saw it, defeating "keep every error." This is
**configuration only** — no code in `platform-observability` performs sampling; point
your OTLP exporter at a collector with tail sampling configured. A deployment without a
tail-sampling collector should set a lower head-sampling probability (e.g. `0.1`) and
accept the trade-off.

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
[`RequestContextMdcFilterTest`](../../platform-observability/src/test/kotlin/com/g33ry/platform/observability/logging/RequestContextMdcFilterTest.kt)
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
