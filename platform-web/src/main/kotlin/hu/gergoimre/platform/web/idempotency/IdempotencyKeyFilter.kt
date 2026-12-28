package hu.gergoimre.platform.web.idempotency

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.web.PlatformWebProperties
import hu.gergoimre.platform.web.error.ProblemResponses
import hu.gergoimre.platform.web.error.Problems
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.servlet.http.Part
import org.springframework.http.HttpStatus
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import org.springframework.web.util.ContentCachingResponseWrapper
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Clock
import java.util.Base64

private const val IDEMPOTENCY_KEY_HEADER = "Idempotency-Key"
private const val REPLAYED_HEADER = "Idempotent-Replayed"
private const val MAX_KEY_LENGTH = 255
private const val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded"

/**
 * The response headers a replay repeats: the ones that describe the result itself.
 * Everything else (security headers, CORS, caching, cookies, hop-by-hop headers) is
 * written fresh for the retry by whatever wrote it the first time, so repeating it would
 * duplicate or leak it. `Content-Type` is stored and replayed separately.
 */
private val REPLAYABLE_HEADERS =
    setOf(
        "location",
        "etag",
        "last-modified",
        "content-location",
        "content-language",
        "content-disposition",
        "link",
        "retry-after",
    )

/**
 * Implements the `Idempotency-Key` HTTP header semantics
 * (draft-ietf-httpapi-idempotency-key-header): scoped to principal+endpoint,
 * insert-first against a unique constraint so only one concurrent attempt ever wins. The
 * request fingerprint covers the method, path, query string and body, so a key reused for
 * a different request is a `422`. Only a signed-in caller's requests are stored: with no
 * [AppPrincipal] there is no one to scope a key to, so the request proceeds unrecorded.
 *
 * | Case | Response |
 * | --- | --- |
 * | No header, endpoint doesn't require one | request proceeds normally |
 * | No header, endpoint is `@RequiresIdempotencyKey` | `400` |
 * | Header seen for the first time | request proceeds; the response is stored |
 * | Header seen again, same request payload | stored status/headers/body replayed with `Idempotent-Replayed: true` |
 * | Header seen again, different request (method, path, query or body) | `422` |
 * | Header currently being processed by another request | `409` |
 * | Header longer than 255 characters | `400` |
 * | Non-multipart body larger than `platform.web.idempotency.max-body-size` | `413` |
 *
 * A response with a server-error status (`5xx`) is never stored as a completed
 * response — [IdempotencyStore.release] is called instead, so a transient failure does
 * not permanently poison the key for a legitimate retry. The same applies if the
 * downstream chain throws.
 */
class IdempotencyKeyFilter(
    private val store: IdempotencyStore,
    private val handlerMapping: RequestMappingHandlerMapping,
    private val clock: Clock,
    private val settings: PlatformWebProperties.Idempotency,
    private val problems: Problems,
    private val objectMapper: JsonMapper,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val handlerMethod = resolveHandlerMethod(request)
        if (handlerMethod == null) {
            filterChain.doFilter(request, response)
            return
        }

        val key = request.getHeader(IDEMPOTENCY_KEY_HEADER)?.takeUnless { it.isBlank() }
        when {
            key == null -> handleMissingKey(handlerMethod, request, response, filterChain)
            key.length > MAX_KEY_LENGTH -> writeProblem(request, response, IdempotencyError.KEY_TOO_LONG)
            else -> handleWithKey(key, handlerMethod, request, response, filterChain)
        }
    }

    private fun handleMissingKey(
        handlerMethod: HandlerMethod,
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        if (requiresIdempotencyKey(handlerMethod)) {
            writeProblem(request, response, IdempotencyError.KEY_REQUIRED)
        } else {
            filterChain.doFilter(request, response)
        }
    }

    private fun handleWithKey(
        key: String,
        handlerMethod: HandlerMethod,
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val principal = currentPrincipal() ?: return filterChain.doFilter(request, response)
        val scope = IdempotencyScope(key, principal.scopeId(), endpointId(handlerMethod))
        when (val outcome = hashRequest(request)) {
            BodyTooLarge -> writeProblem(request, response, IdempotencyError.PAYLOAD_TOO_LARGE)
            UnparseableMultipart -> filterChain.doFilter(request, response)
            is Hashed -> handleHashed(scope, outcome.request, request, response, filterChain)
        }
    }

    private fun handleHashed(
        scope: IdempotencyScope,
        hashedRequest: HashedRequest,
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        when (val begin = store.begin(scope, hashedRequest.hash, clock.instant(), settings.ttl)) {
            IdempotencyBeginResult.InProgress -> {
                writeProblem(request, response, IdempotencyError.IN_PROGRESS)
            }

            is IdempotencyBeginResult.Completed -> {
                if (begin.requestHash != hashedRequest.hash) {
                    writeProblem(request, response, IdempotencyError.PAYLOAD_MISMATCH)
                } else {
                    replay(response, begin.response)
                }
            }

            IdempotencyBeginResult.Began -> {
                processAndStore(hashedRequest.request, response, filterChain, scope)
            }
        }
    }

    /**
     * Fingerprints the whole request: method, path and query string, then the body. A
     * multipart body is hashed part by part as the container parsed it, and a form body
     * from the parameters the container parsed (reading the stream here would leave the
     * controller without them). Any other body is read once, up to the configured
     * maximum, and
     * handed on in a wrapper that can be read again.
     */
    private fun hashRequest(request: HttpServletRequest): HashOutcome {
        val digest = RequestDigest()
        digest.add(request.method)
        digest.add(request.requestURI)
        digest.add(request.queryString)
        return when {
            request.isMultipart() -> {
                parseParts(request)?.let { parts ->
                    digest.addParts(parts)
                    Hashed(HashedRequest(request, digest.finish()))
                } ?: UnparseableMultipart
            }

            request.isForm() -> {
                digest.addParameters(request.parameterMap)
                Hashed(HashedRequest(request, digest.finish()))
            }

            else -> {
                readBody(request)?.let { body ->
                    digest.add(body)
                    Hashed(HashedRequest(CachedBodyHttpServletRequest(request, body), digest.finish()))
                } ?: BodyTooLarge
            }
        }
    }

    /** The body, or null when it is larger than the configured maximum - declared or actual. */
    private fun readBody(request: HttpServletRequest): ByteArray? {
        val limit = settings.maxBodySize.toBytes()
        if (request.contentLengthLong > limit) return null
        val body = request.inputStream.readNBytes(Math.toIntExact(limit) + 1)
        return body.takeIf { it.size <= limit }
    }

    private fun parseParts(request: HttpServletRequest): Collection<Part>? {
        val failure: Exception =
            try {
                return request.parts
            } catch (ex: IOException) {
                ex
            } catch (ex: ServletException) {
                ex
            } catch (ex: IllegalStateException) {
                ex
            }
        logger.debug("Multipart request could not be parsed; leaving it to the dispatcher", failure)
        return null
    }

    private fun processAndStore(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
        scope: IdempotencyScope,
    ) {
        val cachedResponse = ContentCachingResponseWrapper(response)
        try {
            filterChain.doFilter(request, cachedResponse)
            if (cachedResponse.status < HttpStatus.INTERNAL_SERVER_ERROR.value()) {
                val body = cachedResponse.contentAsByteArray
                val stored =
                    StoredResponse(
                        cachedResponse.status,
                        cachedResponse.contentType,
                        body,
                        replayableHeaders(cachedResponse),
                    )
                store.complete(scope, stored, clock.instant())
            } else {
                store.release(scope)
            }
        } catch (
            // Deliberately generic: whatever the downstream chain throws, the in-progress
            // claim must not permanently poison the key — release it and rethrow unchanged.
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            store.release(scope)
            throw e
        } finally {
            cachedResponse.copyBodyToResponse()
        }
    }

    private fun replay(
        response: HttpServletResponse,
        stored: StoredResponse,
    ) {
        response.status = stored.statusCode
        stored.headers.forEach { (name, values) -> values.forEach { response.addHeader(name, it) } }
        stored.contentType?.let { response.contentType = it }
        response.setHeader(REPLAYED_HEADER, "true")
        response.outputStream.write(stored.body)
    }

    private fun replayableHeaders(response: HttpServletResponse): Map<String, List<String>> =
        response.headerNames
            .filter { it.lowercase() in REPLAYABLE_HEADERS }
            .associateWith { response.getHeaders(it).toList() }

    private fun writeProblem(
        request: HttpServletRequest,
        response: HttpServletResponse,
        error: IdempotencyError,
    ) {
        ProblemResponses.write(response, problems.of(error, request.locale), objectMapper)
    }

    private fun currentPrincipal() = SecurityContextHolder.getContext().authentication?.principal as? AppPrincipal

    /** `kind:subject`, so a human and a service client with the same subject never share a key. */
    private fun AppPrincipal.scopeId(): String = "${kind.name.lowercase()}:$subject"

    private fun endpointId(handlerMethod: HandlerMethod): String {
        val method = handlerMethod.method
        return "${method.declaringClass.name}#${method.name}"
    }

    private fun requiresIdempotencyKey(handlerMethod: HandlerMethod): Boolean =
        handlerMethod.getMethodAnnotation(RequiresIdempotencyKey::class.java) != null ||
            handlerMethod.beanType.isAnnotationPresent(RequiresIdempotencyKey::class.java)

    private fun resolveHandlerMethod(request: HttpServletRequest): HandlerMethod? =
        runCatching { handlerMapping.getHandler(request)?.handler as? HandlerMethod }.getOrNull()
}

private data class HashedRequest(
    val request: HttpServletRequest,
    val hash: String,
)

private sealed interface HashOutcome

private data class Hashed(
    val request: HashedRequest,
) : HashOutcome

private data object BodyTooLarge : HashOutcome

/** A multipart body the container could not parse: left to the dispatcher to reject. */
private data object UnparseableMultipart : HashOutcome

private fun HttpServletRequest.mediaType(): String? = contentType?.substringBefore(';')?.trim()

private fun HttpServletRequest.isMultipart() = mediaType()?.startsWith("multipart/", ignoreCase = true) == true

private fun HttpServletRequest.isForm() = mediaType().equals(FORM_MEDIA_TYPE, ignoreCase = true)

/**
 * SHA-256 over length-prefixed fields, so no two different requests can produce the same
 * byte sequence by shifting a boundary between fields.
 */
private class RequestDigest {
    private val digest = MessageDigest.getInstance("SHA-256")

    fun add(value: String?) {
        if (value == null) {
            addInt(-1)
            return
        }
        add(value.toByteArray(Charsets.UTF_8))
    }

    fun add(bytes: ByteArray) {
        addInt(bytes.size)
        digest.update(bytes)
    }

    fun addParameters(parameters: Map<String, Array<String>>) {
        addInt(parameters.size)
        parameters.toSortedMap().forEach { (name, values) ->
            add(name)
            addInt(values.size)
            values.forEach { add(it) }
        }
    }

    fun addParts(parts: Collection<Part>) {
        addInt(parts.size)
        parts.forEach { part ->
            add(part.name)
            add(part.submittedFileName)
            add(part.contentType)
            addLong(part.size)
            part.inputStream.use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var bytesRead = input.read(buffer)
                while (bytesRead >= 0) {
                    digest.update(buffer, 0, bytesRead)
                    bytesRead = input.read(buffer)
                }
            }
        }
    }

    fun finish(): String = Base64.getEncoder().encodeToString(digest.digest())

    private fun addInt(value: Int) {
        digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(value).array())
    }

    private fun addLong(value: Long) {
        digest.update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(value).array())
    }
}
