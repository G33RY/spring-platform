package hu.gergoimre.platform.observability.logging

import jakarta.servlet.FilterChain
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.slf4j.MDC
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class RequestContextMdcFilterTest {
    // OncePerRequestFilter's own dispatch bookkeeping (already-filtered attribute,
    // dispatcher-type checks) needs a real request/response, not a bare mock — a mock
    // that doesn't behave like a real dispatch can make it skip doFilterInternal
    // entirely and fall straight through to the chain.
    private val request = MockHttpServletRequest()
    private val response = MockHttpServletResponse()

    @Test
    fun `stamps every contributor's keys onto the MDC while the chain runs`() {
        val seenDuringChain = mutableMapOf<String, String?>()
        val filterChain =
            FilterChain { _, _ ->
                seenDuringChain["a"] = MDC.get("a")
                seenDuringChain["b"] = MDC.get("b")
            }
        val filter =
            RequestContextMdcFilter(
                listOf(
                    RequestContextContributor { mapOf("a" to "1") },
                    RequestContextContributor { mapOf("b" to "2") },
                ),
            )

        filter.doFilter(request, response, filterChain)

        assertThat(seenDuringChain).isEqualTo(mapOf("a" to "1", "b" to "2"))
    }

    @Test
    fun `clears every added key after the chain completes`() {
        val filter = RequestContextMdcFilter(listOf(RequestContextContributor { mapOf("a" to "1") }))

        filter.doFilter(request, response, FilterChain { _, _ -> })

        assertThat(MDC.get("a")).isNull()
    }

    @Test
    fun `clears added keys even when the chain throws`() {
        val filter = RequestContextMdcFilter(listOf(RequestContextContributor { mapOf("a" to "1") }))

        assertThatThrownBy {
            filter.doFilter(request, response, FilterChain { _, _ -> error("boom") })
        }.hasMessage("boom")

        assertThat(MDC.get("a")).isNull()
    }

    @Test
    fun `does not clear MDC keys that were already set before the filter ran`() {
        MDC.put("preexisting", "kept")
        try {
            val filter = RequestContextMdcFilter(listOf(RequestContextContributor { mapOf("a" to "1") }))

            filter.doFilter(request, response, FilterChain { _, _ -> })

            assertThat(MDC.get("preexisting")).isEqualTo("kept")
        } finally {
            MDC.remove("preexisting")
        }
    }

    @Test
    fun `no contributors means no MDC keys are touched`() {
        val filter = RequestContextMdcFilter(emptyList())
        val chain = FilterChain { _, _ -> assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty() }

        filter.doFilter(request, response, chain)
    }
}
