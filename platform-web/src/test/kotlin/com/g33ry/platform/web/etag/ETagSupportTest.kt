package com.g33ry.platform.web.etag

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowableOfType
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockHttpServletRequest

class ETagSupportTest {
    @Test
    fun `toETag wraps the version in quotes`() {
        assertThat(ETagSupport.toETag(42)).isEqualTo("\"42\"")
    }

    @Test
    fun `no If-Match header means unconditional - no exception`() {
        val request = MockHttpServletRequest()

        ETagSupport.requireIfMatch(request, 42)
    }

    @Test
    fun `a matching If-Match header passes`() {
        val request = MockHttpServletRequest()
        request.addHeader(HttpHeaders.IF_MATCH, "\"42\"")

        ETagSupport.requireIfMatch(request, 42)
    }

    @Test
    fun `If-Match star always passes`() {
        val request = MockHttpServletRequest()
        request.addHeader(HttpHeaders.IF_MATCH, "*")

        ETagSupport.requireIfMatch(request, 42)
    }

    @Test
    fun `a mismatched If-Match header throws ETagMismatchException with the version details`() {
        val request = MockHttpServletRequest()
        request.addHeader(HttpHeaders.IF_MATCH, "\"41\"")

        val exception =
            catchThrowableOfType(ETagMismatchException::class.java) { ETagSupport.requireIfMatch(request, 42) }

        assertThat(exception.errorType).isEqualTo(ETagError.VERSION_MISMATCH)
        assertThat(exception.properties).isEqualTo(mapOf("expectedETag" to "\"42\"", "providedIfMatch" to "\"41\""))
    }
}
