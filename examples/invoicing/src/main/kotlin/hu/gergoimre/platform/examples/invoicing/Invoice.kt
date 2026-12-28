package hu.gergoimre.platform.examples.invoicing

import hu.gergoimre.platform.core.error.ErrorType
import hu.gergoimre.platform.core.error.PlatformException
import hu.gergoimre.platform.core.id.Identifier
import hu.gergoimre.platform.core.money.Money
import java.time.Instant
import java.util.UUID

/** A typed id: an [InvoiceId] can never be passed where another entity's id is expected. */
@JvmInline
value class InvoiceId(
    override val value: UUID,
) : Identifier

enum class InvoiceStatus { OPEN, PAID }

data class Invoice(
    val id: InvoiceId,
    val customer: String,
    val total: Money,
    val status: InvoiceStatus,
    val issuedBy: String,
    val issuedAt: Instant,
    val paidAt: Instant?,
    val version: Long,
)

private const val HTTP_NOT_FOUND = 404
private const val HTTP_CONFLICT = 409
private const val HTTP_UNPROCESSABLE = 422

/** This service's error catalogue; each one renders as an RFC 9457 problem with its `code`. */
enum class InvoiceError(
    override val code: String,
    override val status: Int,
) : ErrorType {
    NOT_FOUND("invoicing.invoice_not_found", HTTP_NOT_FOUND),
    ALREADY_PAID("invoicing.invoice_already_paid", HTTP_CONFLICT) {
        override val message = "This invoice has already been paid"
    },
    CHANGED_CONCURRENTLY("invoicing.invoice_changed", HTTP_CONFLICT) {
        override val message = "The invoice changed while this request was running; read it again and retry"
    },
    NON_POSITIVE_TOTAL("invoicing.non_positive_total", HTTP_UNPROCESSABLE) {
        override val message = "An invoice total must be greater than zero"
    },
}

class InvoiceNotFound(
    id: InvoiceId,
) : PlatformException(InvoiceError.NOT_FOUND, properties = mapOf("invoiceId" to id.value.toString()))
