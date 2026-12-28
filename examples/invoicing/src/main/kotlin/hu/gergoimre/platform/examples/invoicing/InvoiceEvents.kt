package hu.gergoimre.platform.examples.invoicing

import hu.gergoimre.platform.core.event.DomainEvent
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Instant
import java.util.UUID

data class InvoiceIssued(
    override val eventId: UUID,
    override val occurredAt: Instant,
    override val version: Int = 1,
    val invoiceId: UUID,
    val customer: String,
) : DomainEvent

data class InvoicePaid(
    override val eventId: UUID,
    override val occurredAt: Instant,
    override val version: Int = 1,
    val invoiceId: UUID,
) : DomainEvent

private val log = LoggerFactory.getLogger(InvoiceActivityLog::class.java)

/**
 * Reacts to invoice events only after the transaction that raised them commits. A real
 * service would send an email or enqueue work here; the log line carries the request's
 * MDC keys (principal.subject, request.id) because it runs on the request thread.
 */
@Component
class InvoiceActivityLog {
    @TransactionalEventListener
    fun on(event: InvoiceIssued) {
        log.info("Invoice {} issued to {} (event {})", event.invoiceId, event.customer, event.eventId)
    }

    @TransactionalEventListener
    fun on(event: InvoicePaid) {
        log.info("Invoice {} paid (event {})", event.invoiceId, event.eventId)
    }
}
