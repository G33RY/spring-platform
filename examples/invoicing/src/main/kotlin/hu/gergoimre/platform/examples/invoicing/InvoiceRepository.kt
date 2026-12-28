package hu.gergoimre.platform.examples.invoicing

import hu.gergoimre.platform.core.id.getIdentifier
import hu.gergoimre.platform.core.id.setIdentifier
import hu.gergoimre.platform.core.money.CurrencyCode
import hu.gergoimre.platform.core.money.Money
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

/** Plain JDBC. `setIdentifier`/`getIdentifier` bind the typed [InvoiceId] without unwrapping it by hand. */
@Repository
class InvoiceRepository(
    private val jdbc: JdbcTemplate,
) {
    fun insert(invoice: Invoice) {
        jdbc.update(
            """
            INSERT INTO invoices (id, customer, amount, currency, status, issued_by, issued_at, paid_at, version)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
        ) { statement ->
            statement.setIdentifier(1, invoice.id)
            statement.setString(2, invoice.customer)
            statement.setBigDecimal(3, invoice.total.amount)
            statement.setString(4, invoice.total.currency.code)
            statement.setString(5, invoice.status.name)
            statement.setString(6, invoice.issuedBy)
            statement.setTimestamp(7, Timestamp.from(invoice.issuedAt))
            statement.setTimestamp(8, invoice.paidAt?.let(Timestamp::from))
            statement.setLong(9, invoice.version)
        }
    }

    fun find(id: InvoiceId): Invoice? =
        jdbc
            .query("SELECT * FROM invoices WHERE id = ?", ROW_MAPPER, id.value)
            .firstOrNull()

    /** Records the payment only if nobody changed the invoice since [expectedVersion] was read. */
    fun markPaid(
        id: InvoiceId,
        paidAt: Instant,
        expectedVersion: Long,
    ): Boolean =
        jdbc.update(
            "UPDATE invoices SET status = 'PAID', paid_at = ?, version = version + 1 WHERE id = ? AND version = ?",
            Timestamp.from(paidAt),
            id.value,
            expectedVersion,
        ) == 1

    /** One page in (issued_at, id) order, starting strictly after [after] when given. */
    fun page(
        after: Position?,
        limit: Int,
    ): List<Invoice> =
        if (after == null) {
            jdbc.query("SELECT * FROM invoices ORDER BY issued_at, id LIMIT ?", ROW_MAPPER, limit)
        } else {
            jdbc.query(
                "SELECT * FROM invoices WHERE (issued_at, id) > (?, ?) ORDER BY issued_at, id LIMIT ?",
                ROW_MAPPER,
                Timestamp.from(after.issuedAt),
                after.id.value,
                limit,
            )
        }

    data class Position(
        val issuedAt: Instant,
        val id: InvoiceId,
    )

    private companion object {
        val ROW_MAPPER =
            RowMapper { rs: ResultSet, _: Int ->
                Invoice(
                    id = rs.getIdentifier("id", ::InvoiceId),
                    customer = rs.getString("customer"),
                    // numeric(19, 4) comes back with four decimals; show it in the currency's own scale.
                    total = Money.of(rs.getBigDecimal("amount"), CurrencyCode.of(rs.getString("currency"))).scaledToCurrency(),
                    status = InvoiceStatus.valueOf(rs.getString("status")),
                    issuedBy = rs.getString("issued_by"),
                    issuedAt = rs.getTimestamp("issued_at").toInstant(),
                    paidAt = rs.getTimestamp("paid_at")?.toInstant(),
                    version = rs.getLong("version"),
                )
            }
    }
}

/** For callers that only have the raw UUID from a path variable. */
fun UUID.toInvoiceId(): InvoiceId = InvoiceId(this)
