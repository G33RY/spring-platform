package hu.gergoimre.platform.core.event

import java.time.Instant
import java.util.UUID

/**
 * Base contract for a domain event published across module or service boundaries.
 * Implementations add their own payload fields; every event carries a stable identity,
 * the wall-clock time it occurred, and a schema version so a consumer can branch on an
 * older shape without a hard break.
 *
 * [occurredAt] must come from an injected `java.time.Clock` at the call site — never
 * `Instant.now()` — but this interface has no body of its own to enforce that; the
 * clock-discipline gates (detekt's `ForbiddenMethodCall` plus the ArchUnit rule shipped
 * in platform-observability's testFixtures) cover event constructors the same as any
 * other main-source call site.
 */
interface DomainEvent {
    /** A stable identity for this event instance, for dedup on the consuming side. */
    val eventId: UUID

    /** When the event occurred, from the publisher's injected `Clock`. */
    val occurredAt: Instant

    /** The event's schema version, incremented on a breaking payload change. */
    val version: Int
}
