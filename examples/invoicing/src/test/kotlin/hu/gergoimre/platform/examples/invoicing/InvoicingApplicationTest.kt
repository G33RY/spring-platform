package hu.gergoimre.platform.examples.invoicing

import hu.gergoimre.platform.observability.test.MutableClock
import hu.gergoimre.platform.security.edge.LocalTokenMinter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.test.context.ActiveProfiles
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.util.UUID

private const val ACCOUNTANT = "accountant@example.com"
private const val AUDITOR = "auditor@example.com"

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["management.server.port=0"])
@ActiveProfiles("test")
@Testcontainers
@Import(InvoicingApplicationTest.ClockConfiguration::class)
class InvoicingApplicationTest {
    @TestConfiguration
    class ClockConfiguration {
        @Bean
        @Primary
        fun clock(): MutableClock = MutableClock()
    }

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var minter: LocalTokenMinter

    @Autowired
    lateinit var clock: MutableClock

    @Autowired
    lateinit var json: JsonMapper

    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()

    @BeforeEach
    fun freezeTime() {
        clock.fixedAt(Instant.parse("2026-12-28T09:00:00Z"))
    }

    @Test
    fun `issuing an invoice totals its lines and stamps the injected clock`() {
        val response = issue(ACCOUNTANT, invoiceBody("ACME Ltd"))

        assertThat(response.statusCode()).isEqualTo(201)
        assertThat(response.headers().firstValue("ETag")).hasValue("\"0\"")
        val invoice = response.json()
        assertThat(invoice.path("total").path("amount").asString()).isEqualTo("37.50")
        assertThat(invoice.path("total").path("currency").asString()).isEqualTo("EUR")
        assertThat(invoice.path("status").asString()).isEqualTo("OPEN")
        assertThat(invoice.path("issuedBy").asString()).isEqualTo(ACCOUNTANT)
        assertThat(invoice.path("issuedAt").asString()).isEqualTo("2026-12-28T09:00:00Z")
    }

    @Test
    fun `reading an invoice back returns exactly what issuing it returned`() {
        clock.fixedAt(Instant.parse("2026-12-28T09:00:00.123456789Z"))
        val created = issue(ACCOUNTANT, invoiceBody("Round Trip Co")).json()

        val read = send(request("/api/v1/invoices/${created.path("id").asString()}", AUDITOR).GET()).json()
        val listed =
            send(request("/api/v1/invoices?limit=100", AUDITOR).GET())
                .json()
                .path("items")
                .first { it.path("id") == created.path("id") }

        assertThat(read).isEqualTo(created)
        assertThat(listed).isEqualTo(created)
    }

    @Test
    fun `retrying with the same Idempotency-Key replays the first response`() {
        val key = UUID.randomUUID().toString()
        val first = issue(ACCOUNTANT, invoiceBody("Retry Co"), key)
        val retry = issue(ACCOUNTANT, invoiceBody("Retry Co"), key)

        assertThat(retry.statusCode()).isEqualTo(201)
        assertThat(retry.headers().firstValue("Idempotent-Replayed")).hasValue("true")
        assertThat(retry.json().path("id")).isEqualTo(first.json().path("id"))
    }

    @Test
    fun `reusing an Idempotency-Key for a different request is rejected`() {
        val key = UUID.randomUUID().toString()
        issue(ACCOUNTANT, invoiceBody("First Co"), key)
        val other = issue(ACCOUNTANT, invoiceBody("Second Co"), key)

        assertThat(other.statusCode()).isEqualTo(422)
        assertThat(other.problemCode()).isEqualTo("request.idempotency_payload_mismatch")
    }

    @Test
    fun `an issue request without an Idempotency-Key is rejected`() {
        val response = send(request("/api/v1/invoices", ACCOUNTANT).POST(body(invoiceBody("No Key Co"))))

        assertThat(response.statusCode()).isEqualTo(400)
        assertThat(response.problemCode()).isEqualTo("request.idempotency_key_required")
    }

    @Test
    fun `an invalid line is a 400 problem that names the field`() {
        val response = issue(ACCOUNTANT, """{"customer":"ACME","currency":"EUR","lines":[{"description":"x","unitPrice":"abc","quantity":1}]}""")

        assertThat(response.statusCode()).isEqualTo(400)
        assertThat(response.problemCode()).isEqualTo("request.invalid")
        assertThat(response.body()).contains("unitPrice")
    }

    @Test
    fun `an auditor may read but not issue`() {
        val response = issue(AUDITOR, invoiceBody("ACME Ltd"))

        assertThat(response.statusCode()).isEqualTo(403)
        assertThat(response.problemCode()).isEqualTo("auth.forbidden")
    }

    @Test
    fun `a caller without a token gets a 401 problem`() {
        val response = send(HttpRequest.newBuilder(uri("/api/v1/invoices")).GET())

        assertThat(response.statusCode()).isEqualTo(401)
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json")
        assertThat(response.problemCode()).isEqualTo("auth.unauthorized")
    }

    @Test
    fun `an unknown invoice is a 404 problem carrying its id`() {
        val id = UUID.randomUUID()
        val response = send(request("/api/v1/invoices/$id", AUDITOR).GET())

        assertThat(response.statusCode()).isEqualTo(404)
        assertThat(response.problemCode()).isEqualTo("invoicing.invoice_not_found")
        assertThat(response.json().path("invoiceId").asString()).isEqualTo(id.toString())
    }

    @Test
    fun `paying needs the current ETag and records the clock time`() {
        val id = issue(ACCOUNTANT, invoiceBody("Pay Co")).json().path("id").asString()
        clock.advance(Duration.ofDays(3))

        val stale = pay(id, ifMatch = "\"7\"")
        assertThat(stale.statusCode()).isEqualTo(409)
        assertThat(stale.problemCode()).isEqualTo("web.etag.version_mismatch")

        val paid = pay(id, ifMatch = "\"0\"")
        assertThat(paid.statusCode()).isEqualTo(200)
        assertThat(paid.headers().firstValue("ETag")).hasValue("\"1\"")
        assertThat(paid.json().path("status").asString()).isEqualTo("PAID")
        assertThat(paid.json().path("paidAt").asString()).isEqualTo("2026-12-31T09:00:00Z")

        val again = pay(id, ifMatch = "\"1\"")
        assertThat(again.statusCode()).isEqualTo(409)
        assertThat(again.problemCode()).isEqualTo("invoicing.invoice_already_paid")
    }

    @Test
    fun `listing walks every invoice once, in issue order, through signed cursors`() {
        clock.fixedAt(Instant.parse("2030-01-01T00:00:00Z")) // after every other test's invoices
        val issued =
            (1..3).map { n ->
                clock.advance(Duration.ofMinutes(1))
                issue(ACCOUNTANT, invoiceBody("Page Co $n")).json().path("id").asString()
            }

        val seen = mutableListOf<String>()
        var cursor: String? = null
        do {
            val query = "?limit=2" + (cursor?.let { "&cursor=" + URLEncoder.encode(it, Charsets.UTF_8) } ?: "")
            val page = send(request("/api/v1/invoices$query", AUDITOR).GET()).json()
            assertThat(page.path("items").size()).isLessThanOrEqualTo(2)
            page.path("items").forEach { seen += it.path("id").asString() }
            cursor = page.path("nextCursor").takeUnless { it.isNull || it.isMissingNode }?.asString()
        } while (cursor != null)

        assertThat(seen).doesNotHaveDuplicates()
        assertThat(seen.takeLast(3)).containsExactlyElementsOf(issued)
    }

    @Test
    fun `a tampered cursor is a 400 problem`() {
        val response = send(request("/api/v1/invoices?cursor=dGFtcGVyZWQ.c2lnbmF0dXJl", AUDITOR).GET())

        assertThat(response.statusCode()).isEqualTo(400)
        assertThat(response.problemCode()).isEqualTo("paging.invalid_cursor")
    }

    private fun invoiceBody(customer: String) =
        """
        {"customer":"$customer","currency":"EUR","lines":[
          {"description":"Consulting hour","unitPrice":"12.50","quantity":2},
          {"description":"Travel","unitPrice":"12.5","quantity":1}
        ]}
        """.trimIndent()

    private fun issue(
        subject: String,
        body: String,
        idempotencyKey: String = UUID.randomUUID().toString(),
    ) = send(request("/api/v1/invoices", subject).header("Idempotency-Key", idempotencyKey).POST(body(body)))

    private fun pay(
        id: String,
        ifMatch: String,
    ) = send(request("/api/v1/invoices/$id/payment", ACCOUNTANT).header("If-Match", ifMatch).POST(HttpRequest.BodyPublishers.noBody()))

    private fun request(
        path: String,
        subject: String,
    ): HttpRequest.Builder =
        HttpRequest
            .newBuilder(uri(path))
            .header("Authorization", "Bearer ${minter.mintForHuman(subject)}")
            .header("Content-Type", "application/json")

    private fun uri(path: String) = URI.create("http://localhost:$port$path")

    private fun body(json: String) = HttpRequest.BodyPublishers.ofString(json)

    private fun send(request: HttpRequest.Builder): HttpResponse<String> =
        http.send(request.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString())

    private fun HttpResponse<String>.json(): JsonNode = json.readTree(body())

    private fun HttpResponse<String>.problemCode(): String = json().path("code").asString()

    companion object {
        @Container
        @ServiceConnection
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }
}
