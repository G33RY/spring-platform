package com.g33ry.platform.web.error

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.g33ry.platform.core.error.ErrorType
import com.g33ry.platform.core.error.PlatformException
import com.g33ry.platform.core.paging.Cursor
import com.g33ry.platform.core.paging.CursorCodec
import io.micrometer.tracing.Tracer
import io.mockk.every
import io.mockk.mockk
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter
import org.springframework.http.converter.json.ProblemDetailJacksonMixin
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.ErrorResponseException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

private enum class TestError(
    override val code: String,
    override val status: Int,
) : ErrorType {
    NOT_FOUND("test.thing.not_found", 404),
}

private class ThingNotFound(
    id: String,
) : PlatformException(TestError.NOT_FOUND, "Thing not found", mapOf("id" to id))

private class ThingNotFoundWithDefaultMessage(
    id: String,
) : PlatformException(TestError.NOT_FOUND, properties = mapOf("id" to id))

private class ThingNotFoundWithCollidingCodeProperty(
    rawInput: String,
) : PlatformException(TestError.NOT_FOUND, properties = mapOf("code" to rawInput))

private data class CreateThingRequest(
    @field:NotBlank
    val name: String?,
)

// A String (reference type), not a primitive-backed Kotlin Int: jackson-module-kotlin's
// missing-required-constructor-parameter detection only reliably fires for reference
// types, since a missing primitive int just deserializes as 0 with no way to observe
// that it was absent.
private data class StrictThing(
    val name: String,
)

@RestController
@RequestMapping("/test")
private class ExceptionThrowingController {
    @PostMapping("/things")
    fun create(
        @Valid @RequestBody request: CreateThingRequest,
    ): String = "ok-${request.name}"

    @PostMapping("/strict")
    fun strict(
        @RequestBody request: StrictThing,
    ): String = "ok-${request.name}"

    @GetMapping("/platform-exception")
    fun platformException(): String = throw ThingNotFound("42")

    @GetMapping("/platform-exception-default-message")
    fun platformExceptionDefaultMessage(): String = throw ThingNotFoundWithDefaultMessage("42")

    @GetMapping("/platform-exception-colliding-code-property")
    fun platformExceptionCollidingCodeProperty(): String = throw ThingNotFoundWithCollidingCodeProperty("ZZZ")

    @GetMapping("/access-denied")
    fun accessDenied(): String = throw AccessDeniedException("nope")

    @GetMapping("/unauthenticated")
    fun unauthenticated(): String = throw BadCredentialsException("nope")

    @GetMapping("/error-response")
    fun errorResponse(): String = throw ErrorResponseException(HttpStatus.SERVICE_UNAVAILABLE)

    @GetMapping("/boom")
    fun boom(): String = error("secret internal detail that must never leak")

    @GetMapping("/cursor")
    fun cursor(): String {
        CursorCodec("signing-key".toByteArray()).decode(Cursor("tampered"))
        return "unreachable"
    }
}

class FrameworkExceptionHandlerTest {
    private lateinit var mockMvc: MockMvc

    @BeforeEach
    fun setUp() {
        val clock = Clock.fixed(Instant.parse("2026-08-28T12:00:00Z"), ZoneOffset.UTC)
        val tracerProvider = mockk<ObjectProvider<Tracer>>()
        every { tracerProvider.ifAvailable } returns null
        val problems = Problems(clock, tracerProvider)
        // Explicit, not SPI-discovered: findAndRegisterModules() DOES pick up jackson-
        // datatype-jsr310 (Problems.of sets a java.time.Instant "timestamp" property -
        // missing this is a trap, see below) but its SPI-registered JavaTimeModule
        // defaults to WRITE_DATES_AS_TIMESTAMPS, and its SPI-registered KotlinModule
        // does not reproduce the same non-null-parameter strictness as the builder
        // registerKotlinModule() uses - both matter for these tests, so build explicitly.
        //
        // A missing java.time module here is a confusing trap: ExceptionHandlerExceptionResolver
        // invokes the matched @ExceptionHandler, then fails to WRITE the ProblemDetail body
        // (Instant has no serializer) and silently swallows that write failure, rethrowing
        // the ORIGINAL exception instead - so it looks like "the advice isn't being called".
        val objectMapper =
            ObjectMapper()
                .registerKotlinModule()
                .registerModule(JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        objectMapper.addMixIn(ProblemDetail::class.java, ProblemDetailJacksonMixin::class.java)

        mockMvc =
            MockMvcBuilders
                .standaloneSetup(ExceptionThrowingController())
                .setControllerAdvice(FrameworkExceptionHandler(problems))
                .setMessageConverters(MappingJackson2HttpMessageConverter(objectMapper))
                .build()
    }

    @Test
    fun `PlatformException renders with its error's status, code and properties`() {
        mockMvc
            .perform(get("/test/platform-exception"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("test.thing.not_found"))
            .andExpect(jsonPath("$.detail").value("Thing not found"))
            .andExpect(jsonPath("$.id").value("42"))
            .andExpect(jsonPath("$.timestamp").value("2026-08-28T12:00:00Z"))
    }

    @Test
    fun `a PlatformException with no explicit message renders its error type's default message as detail`() {
        mockMvc
            .perform(get("/test/platform-exception-default-message"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("test.thing.not_found"))
            .andExpect(jsonPath("$.detail").value("Not found"))
    }

    @Test
    fun `a properties entry keyed 'code' never overwrites the stable error type code`() {
        mockMvc
            .perform(get("/test/platform-exception-colliding-code-property"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("test.thing.not_found"))
    }

    @Test
    fun `validation violations render with the field name and message`() {
        mockMvc
            .perform(
                post("/test/things")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"name": ""}"""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("request.invalid"))
            .andExpect(jsonPath("$.violations[0].field").value("name"))
    }

    @Test
    fun `a missing required Kotlin field is translated with the field name, not a raw 500`() {
        mockMvc
            .perform(
                post("/test/strict")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("request.malformed"))
            .andExpect(jsonPath("$.field").value("name"))
    }

    @Test
    fun `a non-JSON body is rejected as malformed`() {
        mockMvc
            .perform(
                post("/test/strict")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("not json at all"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("request.malformed"))
    }

    @Test
    fun `AccessDeniedException raised inside the controller renders as 403, not 500`() {
        mockMvc
            .perform(get("/test/access-denied"))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("auth.forbidden"))
    }

    @Test
    fun `AuthenticationException raised inside the controller renders as 401, not 500`() {
        mockMvc
            .perform(get("/test/unauthenticated"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("auth.unauthorized"))
    }

    @Test
    fun `ErrorResponseException keeps its own status`() {
        mockMvc
            .perform(get("/test/error-response"))
            .andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.code").value("request.rejected"))
    }

    @Test
    fun `a tampered cursor renders as 400, not the catch-all 500`() {
        mockMvc
            .perform(get("/test/cursor"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("paging.invalid_cursor"))
    }

    @Test
    fun `an unexpected exception becomes a 500 with no leaked detail`() {
        mockMvc
            .perform(get("/test/boom"))
            .andExpect(status().isInternalServerError)
            .andExpect(jsonPath("$.code").value("internal"))
            .andExpect(jsonPath("$.detail").value("An unexpected error occurred."))
            .andExpect(jsonPath("$.detail", not(containsString("secret"))))
    }
}
