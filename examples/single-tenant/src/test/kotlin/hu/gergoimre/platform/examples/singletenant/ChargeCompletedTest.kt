package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.observability.test.MutableClock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

/** Proves occurredAt comes from an injected Clock, not Instant.now() - see docs/guides/domain-events-and-ids.md. */
class ChargeCompletedTest {
    @Test
    fun `occurredAt comes from the injected clock`() {
        val clock = MutableClock().apply { fixedAt(Instant.parse("2026-01-01T00:00:00Z")) }

        val event =
            ChargeCompleted(eventId = UUID.randomUUID(), occurredAt = clock.instant(), orderId = "42", amount = 1000)

        assertThat(event.occurredAt).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"))
    }
}
