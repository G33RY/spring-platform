package hu.gergoimre.platform.web.idempotency

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.PrincipalKind
import jakarta.servlet.Filter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.core.Ordered
import org.springframework.http.MediaType
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.time.Instant

@SpringBootTest(
    classes = [MultipartTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["platform.web.schema.management=none", "spring.flyway.enabled=false"],
)
class IdempotencyMultipartIntegrationTest {
    @LocalServerPort
    private var port: Int = 0

    @Test
    fun `keyed multipart uploads reach the controller and retain payload mismatch detection`() {
        val key = "multipart-key"
        val first = upload(key, "boundary-one", "first receipt")

        assertThat(first.statusCode()).isEqualTo(200)
        assertThat(first.body()).isEqualTo("expense:receipt.txt:first receipt")

        val replay = upload(key, "boundary-two", "first receipt")

        assertThat(replay.statusCode()).isEqualTo(200)
        assertThat(replay.headers().firstValue("Idempotent-Replayed")).hasValue("true")
        assertThat(replay.body()).isEqualTo(first.body())

        val mismatch = upload(key, "boundary-three", "other receipt")

        assertThat(mismatch.statusCode()).isEqualTo(422)
        assertThat(mismatch.body()).contains("request.idempotency_payload_mismatch")
    }

    @Test
    fun `keyed form posts reach the controller with their fields and retain payload mismatch detection`() {
        val first = postForm("form-key", "amount=5&note=first")

        assertThat(first.statusCode()).isEqualTo(200)
        assertThat(first.body()).isEqualTo("form:5:first")

        val replay = postForm("form-key", "amount=5&note=first")

        assertThat(replay.statusCode()).isEqualTo(200)
        assertThat(replay.headers().firstValue("Idempotent-Replayed")).hasValue("true")
        assertThat(replay.body()).isEqualTo(first.body())

        val mismatch = postForm("form-key", "amount=6&note=first")

        assertThat(mismatch.statusCode()).isEqualTo(422)
    }

    private fun postForm(
        key: String,
        form: String,
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder(URI("http://localhost:$port/form"))
                .header("Content-Type", MediaType.APPLICATION_FORM_URLENCODED_VALUE)
                .header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build()
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
    }

    private fun upload(
        key: String,
        boundary: String,
        content: String,
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder(URI("http://localhost:$port/upload"))
                .header("Content-Type", "multipart/form-data; boundary=$boundary")
                .header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.ofByteArray(multipartBody(boundary, content)))
                .build()
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
    }

    private fun multipartBody(
        boundary: String,
        content: String,
    ): ByteArray {
        val prefix =
            "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"category\"\r\n\r\n" +
                "expense\r\n" +
                "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"receipt.txt\"\r\n" +
                "Content-Type: text/plain\r\n\r\n"
        val suffix = "\r\n--$boundary--\r\n"
        return prefix.toByteArray(StandardCharsets.UTF_8) +
            content.toByteArray(StandardCharsets.UTF_8) +
            suffix.toByteArray(StandardCharsets.UTF_8)
    }
}

@SpringBootTest(
    classes = [MultipartTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "platform.web.schema.management=none",
        "spring.flyway.enabled=false",
        "spring.servlet.multipart.max-file-size=8B",
        "spring.servlet.multipart.max-request-size=8B",
    ],
)
class IdempotencyMultipartSizeLimitIntegrationTest {
    @LocalServerPort
    private var port: Int = 0

    @Test
    fun `oversized keyed multipart upload is rejected with 413 and the key is not consumed`() {
        val first = oversizedUpload("oversized-key")
        val retried = oversizedUpload("oversized-key")

        assertThat(first.statusCode()).isEqualTo(413)
        assertThat(first.body()).contains("request.payload_too_large")
        assertThat(retried.statusCode()).isEqualTo(413)
        assertThat(retried.headers().firstValue("Idempotent-Replayed")).isEmpty()
    }

    private fun oversizedUpload(key: String): HttpResponse<String> {
        val boundary = "size-boundary"
        val body =
            "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"big.txt\"\r\n" +
                "Content-Type: text/plain\r\n\r\n" + "x".repeat(1024) + "\r\n--$boundary--\r\n"
        val request =
            HttpRequest
                .newBuilder(URI("http://localhost:$port/upload"))
                .header("Content-Type", "multipart/form-data; boundary=$boundary")
                .header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
    }
}

@SpringBootConfiguration
@EnableAutoConfiguration(exclude = [DataSourceAutoConfiguration::class, FlywayAutoConfiguration::class])
@Import(MultipartTestConfiguration::class, MultipartTestController::class)
private class MultipartTestApplication

@TestConfiguration(proxyBeanMethods = false)
private class MultipartTestConfiguration {
    @Bean
    fun clock(): Clock = Clock.fixed(Instant.parse("2026-09-19T12:00:00Z"), java.time.ZoneOffset.UTC)

    @Bean
    fun idempotencyStore(): IdempotencyStore = InMemoryIdempotencyStore()

    /** Idempotency applies to signed-in callers only; this test app has no security, so it signs one in. */
    @Bean
    fun signInTestCaller(): FilterRegistrationBean<Filter> =
        FilterRegistrationBean<Filter>(
            Filter { request, response, chain ->
                val caller = AppPrincipal(subject = "tester@example.com", kind = PrincipalKind.HUMAN)
                SecurityContextHolder.getContext().authentication = TestingAuthenticationToken(caller, null)
                try {
                    chain.doFilter(request, response)
                } finally {
                    SecurityContextHolder.clearContext()
                }
            },
        ).apply { order = Ordered.HIGHEST_PRECEDENCE }
}

@RestController
private class MultipartTestController {
    @PostMapping("/upload", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @RequiresIdempotencyKey
    fun upload(
        @RequestParam("category") category: String,
        @RequestParam("file") file: MultipartFile,
    ): String = "$category:${file.originalFilename}:${file.bytes.toString(StandardCharsets.UTF_8)}"

    @PostMapping("/form", consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE])
    @RequiresIdempotencyKey
    fun form(
        @RequestParam("amount") amount: String,
        @RequestParam("note") note: String,
    ): String = "form:$amount:$note"
}

private class InMemoryIdempotencyStore : IdempotencyStore {
    private data class Record(
        val requestHash: String,
        val response: StoredResponse?,
    )

    private val records = mutableMapOf<IdempotencyScope, Record>()

    @Synchronized
    override fun begin(
        scope: IdempotencyScope,
        requestHash: String,
        now: Instant,
        ttl: Duration,
    ): IdempotencyBeginResult {
        val existing = records[scope]
        if (existing == null) {
            records[scope] = Record(requestHash, null)
            return IdempotencyBeginResult.Began
        }
        return existing.response?.let { IdempotencyBeginResult.Completed(existing.requestHash, it) }
            ?: IdempotencyBeginResult.InProgress
    }

    @Synchronized
    override fun complete(
        scope: IdempotencyScope,
        response: StoredResponse,
        now: Instant,
    ) {
        val existing = checkNotNull(records[scope])
        records[scope] = existing.copy(response = response)
    }

    @Synchronized
    override fun release(scope: IdempotencyScope) {
        records.remove(scope)
    }
}
