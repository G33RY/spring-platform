package hu.gergoimre.platform.security.chain

import hu.gergoimre.platform.web.error.Problems
import io.micrometer.tracing.Tracer
import io.mockk.every
import io.mockk.mockk
import jakarta.servlet.FilterChain
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.beans.factory.ObjectProvider
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

/** The decision table of [SameOriginFilter], without the CORS filter that runs before it in the chain. */
class SameOriginFilterTest {
    private val problems =
        Problems(Clock.systemDefaultZone(), mockk<ObjectProvider<Tracer>> { every { ifAvailable } returns null })

    private val withConfiguredOrigins = SameOriginFilter(listOf("https://app.example.com"), problems, JsonMapper())

    private val withNoConfiguredOrigins = SameOriginFilter(emptyList(), problems, JsonMapper())

    private val withAnyOrigin = SameOriginFilter(listOf("*"), problems, JsonMapper())

    @ParameterizedTest(name = "{0} Host={1} Origin={2} Sec-Fetch-Site={3} -> {4}")
    @CsvSource(
        nullValues = ["-"],
        value = [
            "POST,   api.example.com,      -,                            cross-site,  403",
            "PUT,    api.example.com,      -,                            same-site,   403",
            "DELETE, api.example.com,      -,                            same-origin, 200",
            "POST,   api.example.com,      -,                            none,        200",
            "POST,   api.example.com,      https://app.example.com,      cross-site,  200",
            "POST,   api.example.com,      https://app.example.com:443,  -,           200",
            "POST,   internal:8080,        https://app.example.com,      -,           200",
            "POST,   api.example.com,      https://api.example.com,      -,           403",
            "POST,   internal:8080,        https://internal:8080,        -,           403",
            "POST,   api.example.com,      https://evil.example,         -,           403",
            "POST,   api.example.com,      null,                         -,           403",
            "PATCH,  api.example.com,      -,                            -,           200",
            "GET,    api.example.com,      https://evil.example,         cross-site,  200",
        ],
    )
    fun `with origins configured, an older browser's write passes only from one of them, whatever the Host`(
        method: String,
        host: String,
        origin: String?,
        fetchSite: String?,
        expectedStatus: Int,
    ) {
        assertDecision(withConfiguredOrigins, method, host, origin, fetchSite, expectedStatus)
    }

    @ParameterizedTest(name = "{0} Host={1} Origin={2} Sec-Fetch-Site={3} -> {4}")
    @CsvSource(
        nullValues = ["-"],
        value = [
            "POST,   api.example.com,      -,                            cross-site,  403",
            "POST,   api.example.com,      -,                            same-origin, 200",
            "POST,   api.example.com,      https://api.example.com,      -,           200",
            "POST,   api.example.com,      https://api.example.com:443,  -,           200",
            "POST,   api.example.com:8443, https://api.example.com:8443, -,           200",
            "POST,   api.example.com,      https://evil.example,         -,           403",
            "POST,   api.example.com,      null,                         -,           403",
            "PATCH,  api.example.com,      -,                            -,           200",
        ],
    )
    fun `with no origins configured, an older browser's write passes from the request's own host`(
        method: String,
        host: String,
        origin: String?,
        fetchSite: String?,
        expectedStatus: Int,
    ) {
        assertDecision(withNoConfiguredOrigins, method, host, origin, fetchSite, expectedStatus)
    }

    @ParameterizedTest(name = "{0} Host={1} Origin={2} Sec-Fetch-Site={3} -> {4}")
    @CsvSource(
        nullValues = ["-"],
        value = [
            "POST,   api.example.com,      https://evil.example,         cross-site,  403",
            "POST,   api.example.com,      https://evil.example,         same-site,   403",
            "POST,   api.example.com,      https://evil.example,         -,           403",
            "POST,   api.example.com,      https://api.example.com,      same-origin, 200",
            "POST,   api.example.com,      https://api.example.com,      -,           200",
            "GET,    api.example.com,      https://evil.example,         cross-site,  200",
        ],
    )
    fun `an allow-everyone CORS origin never makes a cross-site write trusted`(
        method: String,
        host: String,
        origin: String?,
        fetchSite: String?,
        expectedStatus: Int,
    ) {
        assertDecision(withAnyOrigin, method, host, origin, fetchSite, expectedStatus)
    }

    @Test
    fun `a blank configured origin, as an unset placeholder leaves, counts as no configured origin`() {
        val filter = SameOriginFilter(listOf(""), problems, JsonMapper())

        assertDecision(filter, "POST", "api.example.com", "https://api.example.com", null, 200)
        assertDecision(filter, "POST", "api.example.com", "https://evil.example", null, 403)
    }

    @Suppress("LongParameterList") // one parameterized row, passed through as is
    private fun assertDecision(
        filter: SameOriginFilter,
        method: String,
        host: String,
        origin: String?,
        fetchSite: String?,
        expectedStatus: Int,
    ) {
        val request = MockHttpServletRequest(method, "/api/open")
        // What a servlet container reports for an https request whose Host has no port.
        request.scheme = "https"
        request.serverPort = 443
        request.addHeader("Host", host)
        origin?.let { request.addHeader("Origin", it) }
        fetchSite?.let { request.addHeader("Sec-Fetch-Site", it) }
        val response = MockHttpServletResponse()

        filter.doFilter(request, response, FilterChain { _, _ -> })

        assertThat(response.status).isEqualTo(expectedStatus)
        if (expectedStatus == 403) assertThat(response.contentAsString).contains("request.cross_site_rejected")
    }
}
