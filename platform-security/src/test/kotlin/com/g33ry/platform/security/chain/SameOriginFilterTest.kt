package com.g33ry.platform.security.chain

import com.g33ry.platform.web.error.Problems
import io.micrometer.tracing.Tracer
import io.mockk.every
import io.mockk.mockk
import jakarta.servlet.FilterChain
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.beans.factory.ObjectProvider
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

/** The decision table of [SameOriginFilter], without the CORS filter that runs before it in the chain. */
class SameOriginFilterTest {
    private val filter =
        SameOriginFilter(
            listOf("https://app.example.com"),
            Problems(Clock.systemDefaultZone(), mockk<ObjectProvider<Tracer>> { every { ifAvailable } returns null }),
            JsonMapper(),
        )

    @ParameterizedTest(name = "{0} Host={1} Origin={2} Sec-Fetch-Site={3} -> {4}")
    @CsvSource(
        nullValues = ["-"],
        value = [
            "POST,   api.example.com,     -,                           cross-site,  403",
            "PUT,    api.example.com,     -,                           same-site,   403",
            "DELETE, api.example.com,     -,                           same-origin, 200",
            "POST,   api.example.com,     -,                           none,        200",
            "POST,   api.example.com,     https://app.example.com,     cross-site,  200",
            "POST,   api.example.com,     https://app.example.com:443, -,           200",
            "POST,   api.example.com,     https://api.example.com,     -,           200",
            "POST,   api.example.com:8443, https://api.example.com:8443, -,          200",
            "POST,   api.example.com,     https://evil.example,        -,           403",
            "POST,   api.example.com,     null,                        -,           403",
            "PATCH,  api.example.com,     -,                           -,           200",
            "GET,    api.example.com,     https://evil.example,        cross-site,  200",
        ],
    )
    fun `decides by Origin, Sec-Fetch-Site and Host`(
        method: String,
        host: String,
        origin: String?,
        fetchSite: String?,
        expectedStatus: Int,
    ) {
        val request = MockHttpServletRequest(method, "/api/open")
        request.scheme = "https"
        request.addHeader("Host", host)
        origin?.let { request.addHeader("Origin", it) }
        fetchSite?.let { request.addHeader("Sec-Fetch-Site", it) }
        val response = MockHttpServletResponse()

        filter.doFilter(request, response, FilterChain { _, _ -> })

        assertThat(response.status).isEqualTo(expectedStatus)
        if (expectedStatus == 403) assertThat(response.contentAsString).contains("request.cross_site_rejected")
    }
}
