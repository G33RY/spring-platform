package hu.gergoimre.platform.security.error

import hu.gergoimre.platform.web.error.FrameworkError
import hu.gergoimre.platform.web.error.ProblemDetailLocalizer
import hu.gergoimre.platform.web.error.Problems
import io.micrometer.tracing.Tracer
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.ProblemDetail
import org.springframework.http.converter.json.ProblemDetailJacksonMixin
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.BadCredentialsException
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

class ProblemDetailHandlersTest {
    private val localizer =
        ProblemDetailLocalizer { type, _, locale ->
            when {
                locale.language != "hu" -> null
                type == FrameworkError.UNAUTHORIZED -> "Bejelentkezés szükséges"
                type == FrameworkError.FORBIDDEN -> "Nincs jogosultság"
                else -> null
            }
        }
    private val problems =
        Problems(
            Clock.fixed(Instant.parse("2026-08-28T12:00:00Z"), ZoneOffset.UTC),
            mockk<ObjectProvider<Tracer>> { every { ifAvailable } returns null },
            localizer,
        )
    private val objectMapper =
        JsonMapper.builder().addMixIn(ProblemDetail::class.java, ProblemDetailJacksonMixin::class.java).build()

    @Test
    fun `the 401 entry point writes a localized UTF-8 problem`() {
        val response = MockHttpServletResponse()

        ProblemDetailAuthEntryPoint(problems, objectMapper)
            .commence(hungarianRequest(), response, BadCredentialsException("bad token"))

        assertThat(response.status).isEqualTo(401)
        assertThat(response.contentType).isEqualTo("application/problem+json;charset=UTF-8")
        val body = objectMapper.readTree(response.contentAsByteArray)
        assertThat(body["code"].stringValue()).isEqualTo("auth.unauthorized")
        assertThat(body["detail"].stringValue()).isEqualTo("Bejelentkezés szükséges")
    }

    @Test
    fun `the 401 entry point challenges for a bearer token, with no error details`() {
        val response = MockHttpServletResponse()

        ProblemDetailAuthEntryPoint(problems, objectMapper)
            .commence(MockHttpServletRequest(), response, BadCredentialsException("bad token"))

        assertThat(response.getHeaders("WWW-Authenticate")).containsExactly("Bearer")
    }

    @Test
    fun `the 403 handler writes a localized UTF-8 problem`() {
        val response = MockHttpServletResponse()

        ProblemDetailAccessDeniedHandler(problems, objectMapper)
            .handle(hungarianRequest(), response, AccessDeniedException("denied"))

        assertThat(response.status).isEqualTo(403)
        val body = objectMapper.readTree(response.contentAsByteArray)
        assertThat(body["code"].stringValue()).isEqualTo("auth.forbidden")
        assertThat(body["detail"].stringValue()).isEqualTo("Nincs jogosultság")
    }

    @Test
    fun `without a translation the English detail stays`() {
        val response = MockHttpServletResponse()

        ProblemDetailAuthEntryPoint(problems, objectMapper)
            .commence(MockHttpServletRequest(), response, BadCredentialsException("bad token"))

        val body = objectMapper.readTree(response.contentAsByteArray)
        assertThat(body["detail"].stringValue()).isEqualTo("Unauthorized")
    }

    private fun hungarianRequest(): MockHttpServletRequest {
        val request = MockHttpServletRequest()
        request.addPreferredLocale(Locale.forLanguageTag("hu-HU"))
        return request
    }
}
