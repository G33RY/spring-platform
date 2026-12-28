package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.core.event.DomainEvent
import java.time.Instant
import java.util.UUID

/**
 * A domain event this app could publish after a successful charge - see
 * docs/guides/domain-events-and-ids.md. Not actually published anywhere (this example
 * has no broker/outbox wiring); it exists to show a real, compiling `DomainEvent`
 * implementation.
 */
data class ChargeCompleted(
    override val eventId: UUID,
    override val occurredAt: Instant,
    override val version: Int = 1,
    val orderId: String,
    val amount: Int,
) : DomainEvent
