package hu.gergoimre.platform.examples.invoicing

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest

class RequestIdContributorTest {
    private val contributor = RequestIdContributor()

    @Test
    fun `adds a plain request id to the log context`() {
        val request = MockHttpServletRequest().apply { addHeader("X-Request-Id", "req-42.a_b") }

        assertThat(contributor.contribute(request)).containsExactly(entry("request.id", "req-42.a_b"))
    }

    @Test
    fun `leaves out a request id that could forge log lines`() {
        val request = MockHttpServletRequest().apply { addHeader("X-Request-Id", "abc\nINFO forged line") }

        assertThat(contributor.contribute(request)).isEmpty()
    }

    @Test
    fun `leaves out an overlong request id`() {
        val request = MockHttpServletRequest().apply { addHeader("X-Request-Id", "a".repeat(65)) }

        assertThat(contributor.contribute(request)).isEmpty()
    }

    @Test
    fun `contributes nothing without the header`() {
        assertThat(contributor.contribute(MockHttpServletRequest())).isEmpty()
    }

    private fun entry(
        key: String,
        value: String,
    ) = org.assertj.core.api.Assertions.entry(key, value)
}
