package hu.gergoimre.platform.web.error

import hu.gergoimre.platform.core.error.ErrorType
import io.micrometer.tracing.Span
import io.micrometer.tracing.TraceContext
import io.micrometer.tracing.Tracer
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.HttpStatus
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

class ProblemsTest {
    private val fixedInstant: Instant = Instant.parse("2026-08-28T12:00:00Z")
    private val clock: Clock = Clock.fixed(fixedInstant, ZoneOffset.UTC)

    @Test
    fun `sets status, detail, code and timestamp`() {
        val problems = Problems(clock, tracerProvider(null))

        val detail = problems.of(HttpStatus.NOT_FOUND, "Thing not found", "test.thing.not_found")

        assertThat(detail.status).isEqualTo(404)
        assertThat(detail.detail).isEqualTo("Thing not found")
        assertThat(detail.properties?.get("code")).isEqualTo("test.thing.not_found")
        assertThat(detail.properties?.get("timestamp")).isEqualTo(fixedInstant)
    }

    @Test
    fun `traceId is null when no Tracer bean is available`() {
        val problems = Problems(clock, tracerProvider(null))

        val detail = problems.of(HttpStatus.BAD_REQUEST, "bad", "test.bad")

        assertThat(detail.properties?.get("traceId")).isNull()
    }

    @Test
    fun `traceId comes from the current span when a Tracer is available`() {
        val context = mockk<TraceContext> { every { traceId() } returns "abc123" }
        val span = mockk<Span> { every { context() } returns context }
        val tracer = mockk<Tracer> { every { currentSpan() } returns span }

        val problems = Problems(clock, tracerProvider(tracer))
        val detail = problems.of(HttpStatus.OK, "ok", "test.ok")

        assertThat(detail.properties?.get("traceId")).isEqualTo("abc123")
    }

    @Test
    fun `traceId is null when the tracer has no current span`() {
        val tracer = mockk<Tracer> { every { currentSpan() } returns null }

        val problems = Problems(clock, tracerProvider(tracer))
        val detail = problems.of(HttpStatus.OK, "ok", "test.ok")

        assertThat(detail.properties?.get("traceId")).isNull()
    }

    @Test
    fun `extra adds custom properties`() {
        val problems = Problems(clock, tracerProvider(null))

        val detail =
            problems.of(HttpStatus.CONFLICT, "conflict", "test.conflict") {
                setProperty("accountId", "42")
            }

        assertThat(detail.properties?.get("accountId")).isEqualTo("42")
    }

    private enum class TestError(
        override val code: String,
        override val status: Int,
    ) : ErrorType {
        OUT_OF_STOCK("test.out_of_stock", 409),
    }

    @Test
    fun `an error type renders with its status, code, English message and properties`() {
        val problems = Problems(clock, tracerProvider(null))

        val detail = problems.of(TestError.OUT_OF_STOCK, Locale.ENGLISH, properties = mapOf("sku" to "A-1"))

        assertThat(detail.status).isEqualTo(409)
        assertThat(detail.detail).isEqualTo("Out of stock")
        assertThat(detail.properties?.get("code")).isEqualTo("test.out_of_stock")
        assertThat(detail.properties?.get("sku")).isEqualTo("A-1")
    }

    @Test
    fun `the localizer gets the type, properties and locale and its text becomes the detail`() {
        val seen = mutableListOf<Triple<ErrorType, Map<String, Any?>, Locale>>()
        val localizer =
            ProblemDetailLocalizer { type, properties, locale ->
                seen += Triple(type, properties, locale)
                if (locale.language == "hu") "Elfogyott: ${properties["sku"]}" else null
            }
        val problems = Problems(clock, tracerProvider(null), localizer)
        val hungarian = Locale.forLanguageTag("hu-HU")

        val localized = problems.of(TestError.OUT_OF_STOCK, hungarian, properties = mapOf("sku" to "A-1"))
        val english = problems.of(TestError.OUT_OF_STOCK, Locale.ENGLISH, detail = "Sold out")

        assertThat(localized.detail).isEqualTo("Elfogyott: A-1")
        assertThat(english.detail).isEqualTo("Sold out")
        assertThat(seen.first()).isEqualTo(Triple(TestError.OUT_OF_STOCK, mapOf("sku" to "A-1"), hungarian))
    }

    @Test
    fun `a property named like a framework-owned key is dropped`() {
        val problems = Problems(clock, tracerProvider(null))

        val detail =
            problems.of(TestError.OUT_OF_STOCK, Locale.ENGLISH, properties = mapOf("code" to "spoofed", "sku" to "A-1"))

        assertThat(detail.properties?.get("code")).isEqualTo("test.out_of_stock")
        assertThat(detail.properties?.get("sku")).isEqualTo("A-1")
    }

    @Test
    fun `a status override keeps the type's code`() {
        val problems = Problems(clock, tracerProvider(null))

        val detail =
            problems.of(FrameworkError.REJECTED, Locale.ENGLISH, status = HttpStatus.SERVICE_UNAVAILABLE)

        assertThat(detail.status).isEqualTo(503)
        assertThat(detail.properties?.get("code")).isEqualTo("request.rejected")
    }

    private fun tracerProvider(tracer: Tracer?): ObjectProvider<Tracer> {
        val provider = mockk<ObjectProvider<Tracer>>()
        every { provider.ifAvailable } returns tracer
        return provider
    }
}
