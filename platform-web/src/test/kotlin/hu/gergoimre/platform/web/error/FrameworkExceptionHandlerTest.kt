package hu.gergoimre.platform.web.error

import hu.gergoimre.platform.core.error.ErrorType
import hu.gergoimre.platform.core.error.PlatformException
import hu.gergoimre.platform.core.money.Money
import hu.gergoimre.platform.core.paging.Cursor
import hu.gergoimre.platform.core.paging.CursorCodec
import hu.gergoimre.platform.web.json.MoneyJacksonModule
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
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.http.converter.json.ProblemDetailJacksonMixin
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.ErrorResponseException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.cfg.DateTimeFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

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

private data class PricedThing(
    val price: Money,
)

private data class ThingFilter(
    val id: UUID?,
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

    @PostMapping("/priced")
    fun priced(
        @RequestBody request: PricedThing,
    ): String = "ok-${request.price}"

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

    @GetMapping("/conflict")
    fun conflict(): String = throw ResponseStatusException(HttpStatus.CONFLICT, "Already archived")

    @GetMapping("/unavailable")
    fun unavailable(): String {
        val internalDetail = "pool exhausted on db-7.internal"
        throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, internalDetail)
    }

    @GetMapping("/search")
    fun search(
        @RequestParam q: String,
    ): String = "found-$q"

    @GetMapping("/filter")
    fun filter(
        @ModelAttribute filter: ThingFilter,
    ): String = "filtered-${filter.id}"

    @GetMapping("/things/{id}")
    fun thing(
        @PathVariable id: UUID,
    ): String = "thing-$id"

    @GetMapping("/tenant")
    fun tenant(
        @RequestHeader("X-Tenant") tenant: String,
    ): String = "tenant-$tenant"

    @GetMapping("/json-only", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun jsonOnly(): Map<String, String> = mapOf("ok" to "yes")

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
        // Translates two codes for Hungarian callers only, so every other test still sees
        // the English details.
        val localizer =
            ProblemDetailLocalizer { type, properties, locale ->
                when {
                    locale.language != "hu" -> null
                    type.code == "test.thing.not_found" -> "Nincs ilyen elem: ${properties["id"]}"
                    type == FrameworkError.MALFORMED -> "A kérés törzse nem olvasható (${properties["field"]})"
                    else -> null
                }
            }
        val problems = Problems(clock, tracerProvider, localizer)
        // Explicit: Jackson 3's databind has java.time support built in (no module
        // needed), but the Kotlin module's missing-required-parameter strictness still
        // matters for these tests, so build the mapper explicitly rather than relying on
        // Boot's own auto-configured one.
        //
        // A missing java.time serializer here would be a confusing trap:
        // ExceptionHandlerExceptionResolver invokes the matched @ExceptionHandler, then
        // fails to WRITE the ProblemDetail body and silently swallows that write failure,
        // rethrowing the ORIGINAL exception instead - so it looks like "the advice isn't
        // being called". Jackson 3's built-in java.time support means that trap no longer
        // applies, but the mixin below is still required for ProblemDetail's own
        // "properties" map to serialize as flattened top-level fields.
        val objectMapper =
            JsonMapper
                .builder()
                .addModule(KotlinModule.Builder().build())
                .addModule(MoneyJacksonModule())
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .addMixIn(ProblemDetail::class.java, ProblemDetailJacksonMixin::class.java)
                .build()

        mockMvc =
            MockMvcBuilders
                .standaloneSetup(ExceptionThrowingController())
                .setControllerAdvice(FrameworkExceptionHandler(problems))
                .setMessageConverters(JacksonJsonHttpMessageConverter(objectMapper))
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
    fun `a binding failure names the field with a fixed message, no type name or echoed input`() {
        mockMvc
            .perform(get("/test/filter").param("id", "not-a-uuid"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("request.invalid"))
            .andExpect(jsonPath("$.violations[0].field").value("id"))
            .andExpect(jsonPath("$.violations[0].message").value("Value has the wrong type or format"))
            .andExpect(content().string(not(containsString("java."))))
            .andExpect(content().string(not(containsString("not-a-uuid"))))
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
    fun `a Money with an unknown currency is rejected as malformed, naming the field`() {
        mockMvc
            .perform(
                post("/test/priced")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"price": {"amount": "10.00", "currency": "ZZZ"}}"""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("request.malformed"))
            .andExpect(jsonPath("$.field").value("price"))
    }

    @Test
    fun `a Money with a numeric amount is rejected as malformed`() {
        mockMvc
            .perform(
                post("/test/priced")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"price": {"amount": 10.5, "currency": "EUR"}}"""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("request.malformed"))
    }

    @Test
    fun `a PlatformException's detail is localized for the request's Accept-Language`() {
        mockMvc
            .perform(get("/test/platform-exception").header("Accept-Language", "hu-HU,hu;q=0.9"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("test.thing.not_found"))
            .andExpect(jsonPath("$.detail").value("Nincs ilyen elem: 42"))
    }

    @Test
    fun `a framework error's detail is localized with its properties`() {
        mockMvc
            .perform(
                post("/test/priced")
                    .header("Accept-Language", "hu")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"price": {"amount": 10.5, "currency": "EUR"}}"""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("request.malformed"))
            .andExpect(jsonPath("$.detail").value("A kérés törzse nem olvasható (price)"))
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
    fun `a 4xx status exception keeps its detail, a 5xx one hides it`() {
        mockMvc
            .perform(get("/test/conflict"))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("request.rejected"))
            .andExpect(jsonPath("$.detail").value("Already archived"))
        mockMvc
            .perform(get("/test/unavailable"))
            .andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.code").value("request.rejected"))
            .andExpect(jsonPath("$.detail").value("Request failed"))
    }

    @Test
    fun `an unknown route is a 404 with a code, not the catch-all 500`() {
        mockMvc
            .perform(get("/test/nope"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("request.not_found"))
    }

    @Test
    fun `an unsupported method is a 405 naming the method, with the Allow header`() {
        mockMvc
            .perform(delete("/test/platform-exception"))
            .andExpect(status().isMethodNotAllowed)
            .andExpect(header().string("Allow", containsString("GET")))
            .andExpect(jsonPath("$.code").value("request.method_not_allowed"))
            .andExpect(jsonPath("$.method").value("DELETE"))
    }

    @Test
    fun `an unsupported content type is a 415 with the Accept header`() {
        mockMvc
            .perform(post("/test/strict").contentType(MediaType.TEXT_PLAIN).content("name"))
            .andExpect(status().isUnsupportedMediaType)
            .andExpect(header().exists("Accept"))
            .andExpect(jsonPath("$.code").value("request.unsupported_media_type"))
            .andExpect(jsonPath("$.contentType").value("text/plain"))
    }

    @Test
    fun `an Accept header nothing satisfies is a 406`() {
        mockMvc
            .perform(get("/test/json-only").accept(MediaType.TEXT_PLAIN))
            .andExpect(status().isNotAcceptable)
    }

    @Test
    fun `a missing request parameter or header is a 400 naming it`() {
        mockMvc
            .perform(get("/test/search"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("request.missing_parameter"))
            .andExpect(jsonPath("$.parameter").value("q"))
        mockMvc
            .perform(get("/test/tenant"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("request.missing_header"))
            .andExpect(jsonPath("$.header").value("X-Tenant"))
    }

    @Test
    fun `a path variable of the wrong type is a 400 naming it, not a 500`() {
        mockMvc
            .perform(get("/test/things/not-a-uuid"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("request.invalid_parameter"))
            .andExpect(jsonPath("$.parameter").value("id"))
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
