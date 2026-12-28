package hu.gergoimre.platform.security.error

import hu.gergoimre.platform.web.error.FrameworkError
import hu.gergoimre.platform.web.error.ProblemResponses
import hu.gergoimre.platform.web.error.Problems
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.web.access.AccessDeniedHandler
import tools.jackson.databind.json.JsonMapper

/**
 * Renders a `403` with the same [Problems] shape platform-web's `FrameworkExceptionHandler`
 * uses, so the body looks identical whether the filter chain or a controller-level
 * denial produced it.
 */
class ProblemDetailAccessDeniedHandler(
    private val problems: Problems,
    private val objectMapper: JsonMapper,
) : AccessDeniedHandler {
    override fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        accessDeniedException: AccessDeniedException,
    ) {
        val body = problems.of(FrameworkError.FORBIDDEN, request.locale)
        ProblemResponses.write(response, body, objectMapper)
    }
}
