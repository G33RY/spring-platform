# Get the time from the Clock

Module: `platform-observability` (`PlatformClockAutoConfiguration`, `MutableClock` in
`testFixtures`); enforced across every module.

**No module ever calls a static "now" method:** every timestamp comes from an injected
`java.time.Clock` bean, so a test can hold time still or move it forward. The
[design ADR](../adr/0001-design.md#clock-discipline) explains why.

On this page you'll inject the `Clock`, set its zone, and control time in tests with
[`MutableClock`](#mutableclock-in-tests).

## How the rule is enforced

This rule is enforced two independent ways, in every module, so a slip can't hide behind
either gate alone:

1. **detekt's `ForbiddenMethodCall`** (type resolution, main sources only) — forbids
   `Instant.now()`, `LocalDate.now()`, `LocalDateTime.now()`, `ZonedDateTime.now()`,
   `OffsetDateTime.now()`, `System.currentTimeMillis()`, `System.nanoTime()`,
   `Clock.systemUTC()`, `Clock.systemDefaultZone()`, `Clock.system(ZoneId)` — ten exact
   signatures, configured in [`config/detekt/detekt.yml`](../../config/detekt/detekt.yml).
2. **`ClockDisciplineTest`** (ArchUnit, over compiled bytecode, one copy per module) —
   the same ten signatures, checked against the module's main classes imported via
   ArchUnit's `importPackages` (with `DO_NOT_INCLUDE_TESTS`) — catches anything detekt's
   type-resolution pass might miss.

`platform-core`'s `GateAlignmentTest` reads `config/detekt/detekt.yml` at runtime and
asserts its forbidden-method list is exactly equal to `ClockDisciplineTest`'s — the two
gates are proven to agree, not just assumed to.

## How

Inject `Clock`, call `clock.instant()` (or `Instant.now(clock)`, `LocalDate.now(clock)`,
etc.) instead of the static form:

```kotlin
@Service
class AccountService(private val clock: Clock) {
    fun create(email: String): Account = Account(id = newId(), createdAt = clock.instant(), email = email)
}
```

`platform-observability` supplies the default `Clock` bean:

```kotlin
@AutoConfiguration
@AutoConfigureOrder(Ordered.HIGHEST_PRECEDENCE)
@EnableConfigurationProperties(PlatformClockProperties::class)
class PlatformClockAutoConfiguration(environment: Environment) {
    @Bean
    @ConditionalOnMissingBean(Clock::class)
    fun clock(properties: PlatformClockProperties): Clock = Clock.system(properties.zone)
}
```

## Configuration

| Property | Type | Default | Effect |
| --- | --- | --- | --- |
| `platform.clock.zone` | `ZoneId` | `UTC` | Zone of the default `Clock` bean. |

The zone decides what *today* is: `LocalDate.now(clock)`, `ZonedDateTime.now(clock)` and
`LocalDateTime.now(clock)` read it, while `clock.instant()` is the same in every zone. An
application whose business day is local (an invoice date, a daily cut-off) sets it once:

```yaml
platform:
  clock:
    zone: Europe/Budapest
```

Store and compare instants as before; convert to a local date only where the domain asks
for one. An unknown zone id refuses to boot.

Any `Clock` bean you define yourself — of any name — always wins over the default
(`@ConditionalOnMissingBean(Clock::class)`).

> [!NOTE]
> Before 0.10.0 the scalar `platform.clock` (`system`, or another value to drop the
> default bean) chose the clock. It is gone: a leftover value refuses to boot, naming the
> property. Declare your own `Clock` bean instead of the old "any other value" switch.

**`@AutoConfigureOrder(HIGHEST_PRECEDENCE)`**: this is its own top-level
`@AutoConfiguration`, ordered ahead of every other auto-configuration in this library or
your own — so any other bean method declaring `@ConditionalOnMissingBean(Clock::class)`
sees this `Clock` already registered rather than evaluating its own condition before the
`Clock` exists (which would silently skip the fallback that condition guards).

## `MutableClock` in tests

Shipped in `platform-observability`'s `testFixtures`:

```kotlin
class MutableClock(private var delegate: Clock = Clock.systemUTC()) : Clock() {
    fun fixedAt(instant: Instant, zone: ZoneId = this.zone)
    fun advance(by: Duration)
    fun reset() // the running system clock, in the same zone
}
```

```kotlin
testImplementation(testFixtures("hu.gergoimre.platform:platform-observability:<version>"))
```

```kotlin
private lateinit var clock: MutableClock

@BeforeEach
fun setUp() {
    clock = MutableClock()
    clock.fixedAt(Instant.parse("2026-08-28T12:00:00Z"))
}

@Test
fun `an expired row does not block a retry`() {
    // ... seed a row that expires 24h from clock's current instant ...
    clock.advance(Duration.ofHours(24).plusSeconds(1))
    // ... the row is now expired; assert the retry proceeds ...
}
```

Register it as `@Bean @Primary` in a Spring test configuration to satisfy every plain
`Clock` injection point in the context:

```kotlin
@TestConfiguration
class ClockTestConfiguration {
    @Bean
    @Primary
    fun clock(): MutableClock = MutableClock()
}
```

A unit test that only needs one fixed instant should just pass `Clock.fixed(...)`
directly — reach for `MutableClock` when a test needs to advance time across a sequence
of operations (TTL expiry, key rotation windows, replay logic).

## Behaviour under failure

There is no runtime failure mode here — this is a build-time/test-time guarantee. If you
accidentally write `Instant.now()` in main source, `./gradlew check` fails: either
`detektMain` (type resolution) or the module's `ClockDisciplineTest` (bytecode) catches
it, whichever runs first.

## Testing it

Run `./gradlew :your-module:detekt :your-module:test --tests "*ClockDisciplineTest"` to
confirm the gates themselves; for your own code, assert on `clock.instant()` output
after `fixedAt`/`advance` rather than asserting against real wall-clock time.

## Gotchas

> [!WARNING]
> **One instance per test/context.** If several components share a Spring context, they
> share the same `MutableClock` — reset it between tests (`clock.reset()`, or construct
> a fresh context) rather than assuming isolation.

- **Match the application's zone.** `MutableClock()` is UTC. With
  `platform.clock.zone` set, build it as `MutableClock(Clock.system(ZoneId.of("Europe/Budapest")))`
  so date logic sees the same day in tests; `fixedAt`, `advance` and `reset` keep that zone.
- `withZone(zone)` returns a **new** `MutableClock` wrapping the delegate's zone change —
  it does not mutate the receiver.
- The exemptions from the clock-discipline gates are by **package**, not by directory:
  `ClockDisciplineTest` excludes `hu.gergoimre.platform.observability.time..` (where
  `PlatformClockAutoConfiguration` lives) and `hu.gergoimre.platform.observability.test..`
  (`MutableClock`'s default constructor argument and `reset()` legitimately construct a
  real system clock to start from). Main code in any other package has no exemption.
- Neither gate scans test source at all: every `ClockDisciplineTest` imports with
  `DO_NOT_INCLUDE_TESTS`, and detekt's `ForbiddenMethodCall` only runs on main sources
  (`detektMain`).

## Next steps

- [Publish events and make ids](domain-events-and-ids.md): stamp `occurredAt` from the
  injected `Clock`.
- [Test your application](../testing.md): use `MutableClock` in full-stack tests.
- [Configuration reference](../reference/configuration.md): `platform.clock.zone` and
  every other property.
