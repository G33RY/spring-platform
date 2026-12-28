package hu.gergoimre.platform.examples.invoicing

import hu.gergoimre.platform.core.error.PlatformException
import hu.gergoimre.platform.core.id.deterministicId
import hu.gergoimre.platform.core.money.CurrencyCode
import hu.gergoimre.platform.core.money.Money
import hu.gergoimre.platform.core.paging.Cursor
import hu.gergoimre.platform.core.paging.CursorCodec
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * The domain logic. Every timestamp comes from the injected [Clock] (never `Instant.now()`),
 * so tests move time with `MutableClock` instead of sleeping.
 */
@Service
class InvoiceService(
    private val invoices: InvoiceRepository,
    private val events: ApplicationEventPublisher,
    private val cursors: CursorCodec,
    private val clock: Clock,
) {
    @Transactional
    fun issue(
        customer: String,
        currency: CurrencyCode,
        lines: List<InvoiceLine>,
        issuedBy: String,
    ): Invoice {
        val total = lines.total(currency)
        if (total.amount.signum() <= 0) throw PlatformException(InvoiceError.NON_POSITIVE_TOTAL)
        val now = now()
        val invoice =
            Invoice(
                id = InvoiceId(UUID.randomUUID()),
                customer = customer,
                total = total.scaledToCurrency(),
                status = InvoiceStatus.OPEN,
                issuedBy = issuedBy,
                issuedAt = now,
                paidAt = null,
                version = 0,
            )
        invoices.insert(invoice)
        // The event id is derived from what happened, so publishing the same fact twice
        // (a retry, a replay) yields the same id and consumers can de-duplicate on it.
        val eventId = deterministicId("invoice-issued", invoice.id.value.toString())
        events.publishEvent(InvoiceIssued(eventId, now, invoiceId = invoice.id.value, customer = customer))
        return invoice
    }

    /** Postgres stores microseconds: truncating here makes a read return exactly what a write returned. */
    private fun now(): Instant = clock.instant().truncatedTo(ChronoUnit.MICROS)

    @Transactional(readOnly = true)
    fun get(id: InvoiceId): Invoice = invoices.find(id) ?: throw InvoiceNotFound(id)

    /**
     * Records the payment. [expectedVersion] is the version the caller last saw (its ETag),
     * so a payment based on a stale read fails instead of overwriting a newer change.
     */
    @Transactional
    fun pay(
        id: InvoiceId,
        expectedVersion: Long,
    ): Invoice {
        val invoice = get(id)
        if (invoice.status == InvoiceStatus.PAID) throw PlatformException(InvoiceError.ALREADY_PAID)
        val now = now()
        if (!invoices.markPaid(id, now, expectedVersion)) throw PlatformException(InvoiceError.CHANGED_CONCURRENTLY)
        events.publishEvent(InvoicePaid(deterministicId("invoice-paid", id.value.toString()), now, invoiceId = id.value))
        return get(id)
    }

    /**
     * Keyset pagination: the cursor is the position of the last invoice on the previous page,
     * signed so a client can neither forge nor edit it (a tampered cursor is a 400).
     */
    @Transactional(readOnly = true)
    fun list(
        cursor: Cursor?,
        limit: Int,
    ): InvoicePage {
        val after =
            cursor?.let(cursors::decode)?.let { position ->
                InvoiceRepository.Position(
                    issuedAt = Instant.parse(position.getValue("issuedAt")),
                    id = InvoiceId(UUID.fromString(position.getValue("id"))),
                )
            }
        val rows = invoices.page(after, limit + 1)
        val page = rows.take(limit)
        val next =
            if (rows.size > limit) {
                cursors.encode(mapOf("issuedAt" to page.last().issuedAt.toString(), "id" to page.last().id.value.toString()))
            } else {
                null
            }
        return InvoicePage(page, next)
    }
}

data class InvoicePage(
    val items: List<Invoice>,
    val next: Cursor?,
)

/** One billed line: [unitPrice] times [quantity]. */
data class InvoiceLine(
    val description: String,
    val unitPrice: Money,
    val quantity: Int,
)

/** Exact decimal arithmetic in one currency; [Money] refuses to add two different currencies. */
fun List<InvoiceLine>.total(currency: CurrencyCode): Money =
    fold(Money.zero(currency)) { sum, line -> sum + line.unitPrice * line.quantity }
