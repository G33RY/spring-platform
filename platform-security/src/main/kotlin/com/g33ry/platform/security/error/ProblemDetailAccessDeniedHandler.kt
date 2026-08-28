package com.g33ry.platform.security.error

import com.fasterxml.jackson.databind.ObjectMapper
import com.g33ry.platform.web.error.Problems
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.web.access.AccessDeniedHandler

private const val PROBLEM_JSON = "application/problem+json"

/**
 * Renders a `403` with the same [Problems] shape platform-web's `FrameworkExceptionHandler`
 * uses, so the body looks identical whether the filter chain or a controller-level
 * denial produced it.
 */
class ProblemDetailAccessDeniedHandler(
    private val problems: Problems,
    private val objectMapper: ObjectMapper,
) : AccessDeniedHandler {
    override fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        accessDeniedException: AccessDeniedException,
    ) {
        val body = problems.of(HttpStatus.FORBIDDEN, "Forbidden", "auth.forbidden")
        response.status = HttpStatus.FORBIDDEN.value()
        response.characterEncoding = Charsets.UTF_8.name()
        response.contentType = PROBLEM_JSON
        objectMapper.writeValue(response.writer, body)
    }
}
