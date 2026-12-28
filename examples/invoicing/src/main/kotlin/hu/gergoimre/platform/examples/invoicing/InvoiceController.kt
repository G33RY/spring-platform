package hu.gergoimre.platform.examples.invoicing

import hu.gergoimre.platform.core.money.CurrencyCode
import hu.gergoimre.platform.core.money.Money
import hu.gergoimre.platform.core.paging.Cursor
import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.security.authz.HasAuthority
import hu.gergoimre.platform.web.etag.ETagSupport
import hu.gergoimre.platform.web.idempotency.RequiresIdempotencyKey
import io.micrometer.observation.annotation.Observed
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.util.UUID

/**
 * The HTTP surface. Each endpoint names the one authority it needs; the caller arrives as
 * an [AppPrincipal] whatever the security edge (local, Cloudflare Access, OIDC).
 */
@RestController
@RequestMapping("/api/v1/invoices")
class InvoiceController(
    private val invoices: InvoiceService,
) {
    /** A retried POST with the same Idempotency-Key replays the first response instead of issuing twice. */
    @PostMapping
    @HasAuthority("invoicing:invoices:issue")
    @RequiresIdempotencyKey
    @Observed(name = "invoicing.issue", contextualName = "issuing-invoice")
    fun issue(
        @Valid @RequestBody request: IssueInvoiceRequest,
        principal: AppPrincipal,
    ): ResponseEntity<InvoiceResponse> {
        val lines = request.lines.map { InvoiceLine(it.description, Money.of(it.unitPrice, request.currency), it.quantity) }
        val invoice = invoices.issue(request.customer, request.currency, lines, issuedBy = principal.subject)
        return withETag(HttpStatus.CREATED, invoice)
    }

    @GetMapping("/{id}")
    @HasAuthority("invoicing:invoices:read")
    fun get(
        @PathVariable id: UUID,
    ): ResponseEntity<InvoiceResponse> = withETag(HttpStatus.OK, invoices.get(id.toInvoiceId()))

    /** Send the ETag from a previous GET as If-Match: a payment based on a stale read is a 409. */
    @PostMapping("/{id}/payment")
    @HasAuthority("invoicing:invoices:pay")
    fun pay(
        @PathVariable id: UUID,
        httpRequest: HttpServletRequest,
    ): ResponseEntity<InvoiceResponse> {
        val current = invoices.get(id.toInvoiceId())
        ETagSupport.requireIfMatch(httpRequest, current.version)
        return withETag(HttpStatus.OK, invoices.pay(current.id, current.version))
    }

    @GetMapping
    @HasAuthority("invoicing:invoices:read")
    fun list(
        @RequestParam(required = false) cursor: String?,
        @RequestParam(required = false) limit: Int?,
    ): InvoicePageResponse {
        val page = invoices.list(cursor?.let(::Cursor), pageSize(limit))
        return InvoicePageResponse(page.items.map { it.toResponse() }, page.next?.token)
    }

    private fun withETag(
        status: HttpStatus,
        invoice: Invoice,
    ): ResponseEntity<InvoiceResponse> =
        ResponseEntity
            .status(status)
            .header(HttpHeaders.ETAG, ETagSupport.toETag(invoice.version))
            .body(invoice.toResponse())
}

private const val DEFAULT_PAGE_SIZE = 20
private const val MAX_PAGE_SIZE = 100

/** A positive page size, capped so one request cannot read the whole table. */
private fun pageSize(requested: Int?): Int = (requested ?: DEFAULT_PAGE_SIZE).coerceIn(1, MAX_PAGE_SIZE)

data class IssueInvoiceRequest(
    @field:NotBlank @field:Size(max = 200)
    val customer: String,
    val currency: CurrencyCode,
    @field:NotEmpty @field:Valid
    val lines: List<InvoiceLineRequest>,
)

data class InvoiceLineRequest(
    @field:NotBlank @field:Size(max = 200)
    val description: String,
    /** A decimal string, never a JSON number: floating point cannot represent every amount exactly. */
    @field:Pattern(regexp = "\\d{1,15}(\\.\\d{1,4})?", message = "must be a decimal amount such as 12.50")
    val unitPrice: String,
    @field:Positive
    val quantity: Int,
)

/** [Money] on the wire: the amount as a string, the currency as its ISO code. */
data class MoneyResponse(
    val amount: String,
    val currency: CurrencyCode,
)

data class InvoiceResponse(
    val id: UUID,
    val customer: String,
    val total: MoneyResponse,
    val status: InvoiceStatus,
    val issuedBy: String,
    val issuedAt: Instant,
    val paidAt: Instant?,
)

data class InvoicePageResponse(
    val items: List<InvoiceResponse>,
    val nextCursor: String?,
)

private fun Invoice.toResponse() =
    InvoiceResponse(
        id = id.value,
        customer = customer,
        total = MoneyResponse(total.amount.toPlainString(), total.currency),
        status = status,
        issuedBy = issuedBy,
        issuedAt = issuedAt,
        paidAt = paidAt,
    )
