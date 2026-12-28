package hu.gergoimre.platform.observability.test

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * A [Clock] a test can move. Register it as a `@Bean @Primary` in a test configuration —
 * it also satisfies every plain `Clock` injection point. Unit tests that only need one
 * fixed instant should pass `Clock.fixed(...)` directly instead; this is for
 * integration-style tests that need to advance time across a sequence of operations.
 *
 * One instance per test/context. If several components share a Spring context, they
 * share this clock — reset it between tests rather than relying on a fresh instance.
 *
 * The zone is the delegate's (UTC by default; pass `Clock.system(zone)` to match
 * `platform.clock.zone`) and stays the same through [fixedAt], [advance] and [reset].
 */
class MutableClock(
    private var delegate: Clock = Clock.systemUTC(),
) : Clock() {
    override fun getZone(): ZoneId = delegate.zone

    override fun withZone(zone: ZoneId): Clock = MutableClock(delegate.withZone(zone))

    override fun instant(): Instant = delegate.instant()

    fun fixedAt(
        instant: Instant,
        zone: ZoneId = this.zone,
    ) {
        delegate = fixed(instant, zone)
    }

    fun advance(by: Duration) {
        delegate = offset(delegate, by)
    }

    /** Back to the running system clock, in the same zone. */
    fun reset() {
        delegate = system(delegate.zone)
    }
}
