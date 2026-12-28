package hu.gergoimre.platform.security.error

import hu.gergoimre.platform.web.error.FrameworkError
import hu.gergoimre.platform.web.error.ProblemResponses
import hu.gergoimre.platform.web.error.Problems
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import tools.jackson.databind.json.JsonMapper

/**
 * Renders a `401` with the same [Problems] shape platform-web's `FrameworkExceptionHandler`
 * uses, so the body looks identical whether the filter chain or a controller-level
 * denial produced it.
 */
class ProblemDetailAuthEntryPoint(
    private val problems: Problems,
    private val objectMapper: JsonMapper,
) : AuthenticationEntryPoint {
    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException,
    ) {
        val body = problems.of(FrameworkError.UNAUTHORIZED, request.locale)
        ProblemResponses.write(response, body, objectMapper)
    }
}
