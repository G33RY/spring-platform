package com.g33ry.platform.examples.singletenant

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.g33ry.platform.web.error.Problems
import io.micrometer.tracing.Tracer
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.ObjectProvider
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.access.AccessDeniedException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * Unit-tests the AccessDeniedHandler override directly - see docs/guides/overriding-beans.md.
 * This override only affects a denial at the filter-chain level; @HasAuthority (method
 * security) denials go through FrameworkExceptionHandler.onDenied() instead - see
 * OrdersControllerTest's `a caller without the charge authority is forbidden`.
 */
class CustomAccessDeniedConfigurationTest {
    @Test
    fun `the overridden handler adds a supportUrl property`() {
        val clock = Clock.fixed(Instant.parse("2026-08-28T12:00:00Z"), ZoneOffset.UTC)
        val noTracer = mockk<ObjectProvider<Tracer>> { every { ifAvailable } returns null }
        val problems = Problems(clock, noTracer)
        val objectMapper = ObjectMapper().registerModule(JavaTimeModule())
        val handler = CustomAccessDeniedConfiguration().problemDetailAccessDeniedHandler(problems, objectMapper)
        val response = MockHttpServletResponse()

        handler.handle(MockHttpServletRequest(), response, AccessDeniedException("nope"))

        assertThat(response.status).isEqualTo(403)
        assertThat(response.contentAsString).contains("auth.forbidden")
        assertThat(response.contentAsString).contains("https://support.example.com")
    }
}
