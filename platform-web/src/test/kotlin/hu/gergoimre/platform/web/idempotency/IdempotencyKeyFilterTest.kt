package hu.gergoimre.platform.web.idempotency

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.PrincipalKind
import hu.gergoimre.platform.observability.test.MutableClock
import hu.gergoimre.platform.web.PlatformWebProperties
import hu.gergoimre.platform.web.error.ProblemDetailLocalizer
import hu.gergoimre.platform.web.error.Problems
import io.micrometer.tracing.Tracer
import io.mockk.every
import io.mockk.mockk
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.postgresql.Driver
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SimpleDriverDataSource
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.util.unit.DataSize
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.support.StaticWebApplicationContext
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.Instant
import java.util.Locale

@RestController
@RequestMapping("/orders")
private class OrdersTestController {
    @PostMapping("/{id}/charge")
    @RequiresIdempotencyKey
    fun charge(
        @PathVariable id: String,
    ): String = "charged-$id"

    @PostMapping("/{id}/note")
    fun note(
        @PathVariable id: String,
    ): String = "noted-$id"
}

/**
 * Exercises [IdempotencyKeyFilter] against a real Postgres, covering every case the
 * IETF draft (and the `@RequiresIdempotencyKey` extension) describes: first-time
 * success, replay of a completed response, a payload mismatch, a concurrent in-progress
 * request, and a missing required key.
 */
@Testcontainers
class IdempotencyKeyFilterTest {
    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var store: IdempotencyStore
    private lateinit var handlerMapping: RequestMappingHandlerMapping
    private lateinit var clock: MutableClock

    @BeforeEach
    fun setUp() {
        val dataSource =
            SimpleDriverDataSource().apply {
                setDriverClass(Driver::class.java)
                url = postgres.jdbcUrl
                username = postgres.username
                password = postgres.password
            }
        jdbcTemplate = JdbcTemplate(dataSource)
        jdbcTemplate.execute("DROP TABLE IF EXISTS idempotency_keys")
        readSchemaDdl().forEach { jdbcTemplate.execute(it) }
        store = JdbcIdempotencyStore(jdbcTemplate)

        val context = StaticWebApplicationContext()
        context.registerSingleton("ordersTestController", OrdersTestController::class.java)
        context.refresh()
        handlerMapping = RequestMappingHandlerMapping()
        handlerMapping.setApplicationContext(context)
        handlerMapping.afterPropertiesSet()

        clock = MutableClock()
        clock.fixedAt(Instant.parse("2026-08-28T12:00:00Z"))
        signIn(ALICE)
    }

    @AfterEach
    fun signOut() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `the same key on another path with the same body returns 422`() {
        val filter = newFilter()
        filter.doFilter(chargeRequest("key-path"), MockHttpServletResponse(), controllerChain())

        val response = MockHttpServletResponse()
        val otherOrder = chargeRequest("key-path").apply { requestURI = "/orders/2/charge" }
        filter.doFilter(otherOrder, response, FilterChain { _, _ -> error("must not process") })

        assertThat(response.status).isEqualTo(422)
        assertThat(response.contentAsString).contains("request.idempotency_payload_mismatch")
    }

    @Test
    fun `the same key with another query string returns 422`() {
        val filter = newFilter()
        val first = chargeRequest("key-query").apply { queryString = "amount=1" }
        filter.doFilter(first, MockHttpServletResponse(), controllerChain())

        val response = MockHttpServletResponse()
        val otherQuery = chargeRequest("key-query").apply { queryString = "amount=2" }
        filter.doFilter(otherQuery, response, FilterChain { _, _ -> error("must not process") })

        assertThat(response.status).isEqualTo(422)
    }

    @Test
    fun `a keyed body above the configured maximum returns 413 without reaching the controller`() {
        val response = MockHttpServletResponse()

        newFilter(maxBodySize = DataSize.ofBytes(8)).doFilter(
            chargeRequest("key-big", body = "x".repeat(9)),
            response,
            FilterChain { _, _ -> error("must not process") },
        )

        assertThat(response.status).isEqualTo(413)
        assertThat(response.contentAsString).contains("request.idempotency_payload_too_large")
    }

    @Test
    fun `a keyed body declared above the maximum returns 413 before it is read`() {
        val request =
            object : MockHttpServletRequest("POST", "/orders/1/charge") {
                override fun getContentLengthLong(): Long = 1_000_000_000L

                override fun getInputStream(): ServletInputStream = error("the body must not be read")
            }.apply { addHeader("Idempotency-Key", "key-declared") }
        val response = MockHttpServletResponse()

        newFilter(maxBodySize = DataSize.ofBytes(8)).doFilter(request, response, FilterChain { _, _ -> error("x") })

        assertThat(response.status).isEqualTo(413)
    }

    @Test
    fun `a keyed body of exactly the maximum is processed and replayed`() {
        val filter = newFilter(maxBodySize = DataSize.ofBytes(8))
        filter.doFilter(chargeRequest("key-edge", body = "x".repeat(8)), MockHttpServletResponse(), controllerChain())

        val replay = MockHttpServletResponse()
        filter.doFilter(chargeRequest("key-edge", body = "x".repeat(8)), replay, FilterChain { _, _ -> error("x") })

        assertThat(replay.getHeader("Idempotent-Replayed")).isEqualTo("true")
    }

    @Test
    fun `a key longer than 255 characters returns 400`() {
        val response = MockHttpServletResponse()

        newFilter().doFilter(chargeRequest("k".repeat(256)), response, FilterChain { _, _ -> error("x") })

        assertThat(response.status).isEqualTo(400)
        assertThat(response.contentAsString).contains("request.idempotency_key_too_long")
    }

    @Test
    fun `a key of 255 characters is accepted`() {
        val response = MockHttpServletResponse()

        newFilter().doFilter(chargeRequest("k".repeat(255)), response, controllerChain())

        assertThat(response.status).isEqualTo(200)
    }

    @Test
    fun `an unauthenticated request is never stored or replayed`() {
        SecurityContextHolder.clearContext()
        val filter = newFilter()
        var processed = 0
        val countingChain =
            FilterChain { req, resp ->
                processed++
                controllerChain().doFilter(req, resp)
            }

        filter.doFilter(noteRequest("key-anon"), MockHttpServletResponse(), countingChain)
        val second = MockHttpServletResponse()
        filter.doFilter(noteRequest("key-anon"), second, countingChain)

        assertThat(processed).isEqualTo(2)
        assertThat(second.getHeader("Idempotent-Replayed")).isNull()
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM idempotency_keys", Long::class.java)).isZero()
    }

    @Test
    fun `a human and a service with the same subject never share a key`() {
        val filter = newFilter()
        filter.doFilter(chargeRequest("key-kind"), MockHttpServletResponse(), controllerChain("""{"for":"human"}"""))

        signIn(AppPrincipal(subject = ALICE.subject, kind = PrincipalKind.SERVICE))
        val response = MockHttpServletResponse()
        filter.doFilter(chargeRequest("key-kind"), response, controllerChain("""{"for":"service"}"""))

        assertThat(response.getHeader("Idempotent-Replayed")).isNull()
        assertThat(response.contentAsString).isEqualTo("""{"for":"service"}""")
    }

    @Test
    fun `a replay repeats only headers that describe the result, never security or CORS headers`() {
        val filter = newFilter()
        val chain =
            FilterChain { _, resp ->
                val response = resp as HttpServletResponse
                response.status = 201
                response.contentType = "application/json"
                response.setHeader("Location", "/orders/1/charges/7")
                response.setHeader("Access-Control-Allow-Origin", "https://app.example.com")
                response.setHeader("Vary", "Origin")
                response.setHeader("Cache-Control", "no-store")
                response.setHeader("X-Frame-Options", "DENY")
                response.setHeader("Content-Security-Policy", "default-src 'none'")
                response.setHeader("Strict-Transport-Security", "max-age=31536000")
                response.setHeader("X-Internal-Debug", "node-7")
                response.outputStream.write("{}".toByteArray())
            }
        filter.doFilter(chargeRequest("key-headers"), MockHttpServletResponse(), chain)

        val replay = MockHttpServletResponse()
        filter.doFilter(chargeRequest("key-headers"), replay, FilterChain { _, _ -> error("must not reprocess") })

        assertThat(replay.headerNames).containsExactlyInAnyOrder("Location", "Content-Type", "Idempotent-Replayed")
    }

    @Test
    fun `first request with a key processes normally and returns the handler's response`() {
        val request = chargeRequest("key-1")
        val response = MockHttpServletResponse()

        newFilter().doFilter(request, response, controllerChain("""{"ok":true}"""))

        assertThat(response.status).isEqualTo(200)
        assertThat(response.contentAsString).isEqualTo("""{"ok":true}""")
    }

    @Test
    fun `a repeat request with the same key and payload replays the stored response without reprocessing`() {
        val filter = newFilter()
        filter.doFilter(chargeRequest("key-2"), MockHttpServletResponse(), controllerChain("""{"ok":true}"""))

        var chainCalled = false
        val response2 = MockHttpServletResponse()
        filter.doFilter(chargeRequest("key-2"), response2, FilterChain { _, _ -> chainCalled = true })

        assertThat(chainCalled).isFalse()
        assertThat(response2.status).isEqualTo(200)
        assertThat(response2.contentAsString).isEqualTo("""{"ok":true}""")
    }

    @Test
    fun `a repeat request with the same key but a different payload returns 422`() {
        val filter = newFilter()
        filter.doFilter(
            chargeRequest("key-3", body = """{"amount":10}"""),
            MockHttpServletResponse(),
            controllerChain(),
        )

        val response2 = MockHttpServletResponse()
        filter.doFilter(chargeRequest("key-3", body = """{"amount":20}"""), response2, controllerChain())

        assertThat(response2.status).isEqualTo(422)
    }

    @Test
    fun `a concurrent request with a key already in progress returns 409`() {
        val endpoint = "${OrdersTestController::class.java.name}#charge"
        val scope = IdempotencyScope("key-4", "human:alice@example.com", endpoint)
        store.begin(scope, "some-hash", clock.instant(), Duration.ofHours(HOURS_24))

        val response = MockHttpServletResponse()
        newFilter().doFilter(chargeRequest("key-4"), response, controllerChain())

        assertThat(response.status).isEqualTo(409)
    }

    @Test
    fun `a missing key on an endpoint that requires one returns 400`() {
        val response = MockHttpServletResponse()

        newFilter().doFilter(MockHttpServletRequest("POST", "/orders/1/charge"), response, controllerChain())

        assertThat(response.status).isEqualTo(400)
    }

    @Test
    fun `a problem the filter writes is UTF-8 problem JSON`() {
        val response = MockHttpServletResponse()

        newFilter().doFilter(MockHttpServletRequest("POST", "/orders/1/charge"), response, controllerChain())

        assertThat(response.contentType).isEqualTo("application/problem+json;charset=UTF-8")
        assertThat(response.characterEncoding).isEqualTo("UTF-8")
    }

    @Test
    fun `a problem the filter writes is localized for the request's locale and survives as UTF-8`() {
        val localizer =
            ProblemDetailLocalizer { type, _, locale ->
                val hungarian = locale.language == "hu" && type == IdempotencyError.KEY_REQUIRED
                if (hungarian) "Az Idempotency-Key kötelező" else null
            }
        val request = MockHttpServletRequest("POST", "/orders/1/charge")
        request.addPreferredLocale(Locale.forLanguageTag("hu"))
        val response = MockHttpServletResponse()

        newFilter(localizer).doFilter(request, response, controllerChain())

        val body = JsonMapper().readTree(response.contentAsByteArray)
        assertThat(body["detail"].stringValue()).isEqualTo("Az Idempotency-Key kötelező")
        assertThat(body["properties"]["code"].stringValue()).isEqualTo("request.idempotency_key_required")
    }

    @Test
    fun `a missing key on an endpoint that does not require one proceeds normally`() {
        val response = MockHttpServletResponse()
        val request = MockHttpServletRequest("POST", "/orders/1/note")

        newFilter().doFilter(request, response, controllerChain("""{"noted":true}"""))

        assertThat(response.status).isEqualTo(200)
        assertThat(response.contentAsString).isEqualTo("""{"noted":true}""")
    }

    @Test
    fun `a server error response is not stored - a retry with the same key reprocesses`() {
        val filter = newFilter()
        val failingChain = FilterChain { _, resp -> (resp as HttpServletResponse).status = 503 }
        filter.doFilter(chargeRequest("key-5"), MockHttpServletResponse(), failingChain)

        var secondAttemptRan = false
        val response2 = MockHttpServletResponse()
        filter.doFilter(
            chargeRequest("key-5"),
            response2,
            FilterChain { _, resp ->
                secondAttemptRan = true
                (resp as HttpServletResponse).status = 200
            },
        )

        assertThat(secondAttemptRan).isTrue()
        assertThat(response2.status).isEqualTo(200)
    }

    @Test
    fun `an expired in-progress row does not block a retry with the same key`() {
        val endpoint = "${OrdersTestController::class.java.name}#charge"
        val scope = IdempotencyScope("key-6", "human:alice@example.com", endpoint)
        store.begin(scope, "some-hash", clock.instant(), Duration.ofHours(HOURS_24))
        clock.advance(Duration.ofHours(HOURS_24).plusSeconds(1))

        var chainCalled = false
        val response = MockHttpServletResponse()
        newFilter().doFilter(
            chargeRequest("key-6"),
            response,
            FilterChain { _, resp ->
                chainCalled = true
                (resp as HttpServletResponse).status = 200
            },
        )

        assertThat(chainCalled).isTrue()
        assertThat(response.status).isEqualTo(200)
    }

    @Test
    fun `an expired completed row is not replayed - a new attempt reprocesses`() {
        val filter = newFilter()
        filter.doFilter(chargeRequest("key-7"), MockHttpServletResponse(), controllerChain("""{"first":true}"""))
        clock.advance(Duration.ofHours(HOURS_24).plusSeconds(1))

        val response2 = MockHttpServletResponse()
        filter.doFilter(chargeRequest("key-7"), response2, controllerChain("""{"second":true}"""))

        assertThat(response2.status).isEqualTo(200)
        assertThat(response2.contentAsString).isEqualTo("""{"second":true}""")
        assertThat(response2.getHeader("Idempotent-Replayed")).isNull()
    }

    @Test
    fun `a replayed 201 carries the original Location and ETag headers and the body byte-identical`() {
        val filter = newFilter()
        val creatingChain =
            FilterChain { _, resp ->
                val response = resp as HttpServletResponse
                response.status = 201
                response.contentType = "application/json"
                response.setHeader("Location", "/orders/1/charges/42")
                response.setHeader("ETag", "\"v1\"")
                response.setHeader("Set-Cookie", "session=secret")
                response.outputStream.write("""{"id":42}""".toByteArray())
            }
        val response1 = MockHttpServletResponse()
        filter.doFilter(chargeRequest("key-8"), response1, creatingChain)

        val response2 = MockHttpServletResponse()
        filter.doFilter(chargeRequest("key-8"), response2, FilterChain { _, _ -> error("must not reprocess") })

        assertThat(response2.status).isEqualTo(201)
        assertThat(response2.contentAsByteArray).isEqualTo(response1.contentAsByteArray)
        assertThat(response2.contentType).isEqualTo("application/json")
        assertThat(response2.getHeader("Location")).isEqualTo("/orders/1/charges/42")
        assertThat(response2.getHeader("ETag")).isEqualTo("\"v1\"")
        assertThat(response2.getHeader("Set-Cookie")).isNull()
        assertThat(response2.getHeader("Idempotent-Replayed")).isEqualTo("true")
    }

    private fun signIn(principal: AppPrincipal) {
        SecurityContextHolder.getContext().authentication = TestingAuthenticationToken(principal, null)
    }

    private fun noteRequest(idempotencyKey: String): MockHttpServletRequest =
        MockHttpServletRequest("POST", "/orders/1/note").apply {
            addHeader("Idempotency-Key", idempotencyKey)
            setContent("{}".toByteArray())
        }

    private fun chargeRequest(
        idempotencyKey: String,
        body: String = "{}",
    ): MockHttpServletRequest {
        val request = MockHttpServletRequest("POST", "/orders/1/charge")
        request.addHeader("Idempotency-Key", idempotencyKey)
        request.setContent(body.toByteArray())
        return request
    }

    private fun controllerChain(body: String = """{"ok":true}""") =
        FilterChain { _, resp ->
            val response = resp as HttpServletResponse
            response.status = 200
            response.contentType = "application/json"
            response.outputStream.write(body.toByteArray())
        }

    private fun newFilter(
        localizer: ProblemDetailLocalizer = ProblemDetailLocalizer.DEFAULT,
        maxBodySize: DataSize = DataSize.ofMegabytes(1),
    ): IdempotencyKeyFilter {
        val tracerProvider = mockk<ObjectProvider<Tracer>>()
        every { tracerProvider.ifAvailable } returns null
        val problems = Problems(clock, tracerProvider, localizer)
        // A bare JsonMapper() suffices: Jackson 3's databind has java.time support
        // (needed for the Instant "timestamp" property Problems.of sets) built in.
        val objectMapper = JsonMapper()
        val settings = PlatformWebProperties.Idempotency(ttl = Duration.ofHours(HOURS_24), maxBodySize = maxBodySize)
        return IdempotencyKeyFilter(store, handlerMapping, clock, settings, problems, objectMapper)
    }

    private fun readSchemaDdl(): List<String> =
        javaClass
            .getResourceAsStream("/platform/web/schema/V1__idempotency.sql")!!
            .bufferedReader()
            .readText()
            .split(";")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private companion object {
        const val HOURS_24 = 24L
        val ALICE = AppPrincipal(subject = "alice@example.com", kind = PrincipalKind.HUMAN)

        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }
}
