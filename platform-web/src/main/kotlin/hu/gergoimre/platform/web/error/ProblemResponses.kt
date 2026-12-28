package hu.gergoimre.platform.web.error

import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.ProblemDetail
import tools.jackson.databind.json.JsonMapper

/**
 * Writes a [ProblemDetail] straight to a servlet response, for code that runs before
 * Spring MVC's message converters: servlet filters and Spring Security's entry point,
 * access-denied handler and CORS processor. Every such writer goes through here, so a
 * filter-written problem has the same status, `application/problem+json` content type
 * and UTF-8 body as one [FrameworkExceptionHandler] returns. Without the explicit
 * encoding a servlet container falls back to ISO-8859-1 and a non-ASCII `detail`
 * (e.g. a localized one) is garbled.
 */
object ProblemResponses {
    const val PROBLEM_JSON = "application/problem+json"

    fun write(
        response: HttpServletResponse,
        problem: ProblemDetail,
        objectMapper: JsonMapper,
    ) {
        response.status = problem.status
        response.characterEncoding = Charsets.UTF_8.name()
        response.contentType = PROBLEM_JSON
        objectMapper.writeValue(response.writer, problem)
    }
}
