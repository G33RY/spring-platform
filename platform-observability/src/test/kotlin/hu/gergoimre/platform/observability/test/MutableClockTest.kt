package hu.gergoimre.platform.observability.test

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

private val BUDAPEST: ZoneId = ZoneId.of("Europe/Budapest")
private val NOON_UTC: Instant = Instant.parse("2026-08-28T12:00:00Z")

class MutableClockTest {
    @Test
    fun `fixedAt, advance and reset move the instant`() {
        val clock = MutableClock()

        clock.fixedAt(NOON_UTC)
        assertThat(clock.instant()).isEqualTo(NOON_UTC)
        clock.advance(Duration.ofMinutes(5))
        assertThat(clock.instant()).isEqualTo(NOON_UTC.plusSeconds(300))
        clock.reset()
        assertThat(clock.instant()).isAfter(NOON_UTC)
    }

    @Test
    fun `the default zone is UTC`() {
        val clock = MutableClock()

        clock.fixedAt(NOON_UTC)

        assertThat(clock.zone).isEqualTo(ZoneOffset.UTC)
    }

    @Test
    fun `a clock in another zone keeps it through fixedAt, advance and reset`() {
        val clock = MutableClock(Clock.fixed(NOON_UTC, BUDAPEST))

        clock.fixedAt(NOON_UTC)
        assertThat(clock.zone).isEqualTo(BUDAPEST)
        clock.advance(Duration.ofHours(1))
        assertThat(clock.zone).isEqualTo(BUDAPEST)
        clock.reset()
        assertThat(clock.zone).isEqualTo(BUDAPEST)
    }

    @Test
    fun `fixedAt can still move the clock to another zone`() {
        val clock = MutableClock()

        clock.fixedAt(NOON_UTC, BUDAPEST)

        assertThat(clock.zone).isEqualTo(BUDAPEST)
    }
}
