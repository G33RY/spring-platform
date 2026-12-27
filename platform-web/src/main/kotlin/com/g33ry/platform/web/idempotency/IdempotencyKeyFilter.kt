package com.g33ry.platform.web.idempotency

import com.g33ry.platform.core.security.AppPrincipal
import com.g33ry.platform.web.error.Problems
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
import java.time.Duration
import java.util.Base64

private const val IDEMPOTENCY_KEY_HEADER = "Idempotency-Key"
private const val PROBLEM_JSON = "application/problem+json"
private const val REPLAYED_HEADER = "Idempotent-Replayed"

private val NON_REPLAYABLE_HEADERS =
    setOf(
        "connection",
        "keep-alive",
        "transfer-encoding",
        "content-length",
        "content-type",
        "date",
        "set-cookie",
        "upgrade",
        "proxy-authenticate",
        "proxy-authorization",
        "te",
        "trailer",
    )

/**
 * Implements the `Idempotency-Key` HTTP header semantics
 * (draft-ietf-httpapi-idempotency-key-header): scoped to principal+endpoint,
 * insert-first against a unique constraint so only one concurrent attempt ever wins.
 *
 * | Case | Response |
 * | --- | --- |
 * | No header, endpoint doesn't require one | request proceeds normally |
 * | No header, endpoint is `@RequiresIdempotencyKey` | `400` |
 * | Header seen for the first time | request proceeds; the response is stored |
 * | Header seen again, same request payload | stored status/headers/body replayed with `Idempotent-Replayed: true` |
 * | Header seen again, different request payload | `422` |
 * | Header currently being processed by another request | `409` |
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
    private val ttl: Duration,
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
        if (key == null) {
            handleMissingKey(handlerMethod, request, response, filterChain)
            return
        }

        handleWithKey(key, handlerMethod, request, response, filterChain)
    }

    private fun handleMissingKey(
        handlerMethod: HandlerMethod,
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        if (requiresIdempotencyKey(handlerMethod)) {
            writeProblem(
                response,
                HttpStatus.BAD_REQUEST,
                "request.idempotency_key_required",
                "The Idempotency-Key header is required for this request",
            )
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
        val hashedRequest = hashRequest(request)
        if (hashedRequest == null) {
            filterChain.doFilter(request, response)
            return
        }
        val endpoint = endpointId(handlerMethod)
        val scope = IdempotencyScope(key = key, principalSubject = currentPrincipalSubject(), endpoint = endpoint)
        val now = clock.instant()

        when (val begin = store.begin(scope, hashedRequest.hash, now, ttl)) {
            IdempotencyBeginResult.InProgress -> {
                writeProblem(
                    response,
                    HttpStatus.CONFLICT,
                    "request.idempotency_in_progress",
                    "A request with this Idempotency-Key is already being processed",
                )
            }

            is IdempotencyBeginResult.Completed -> {
                if (begin.requestHash != hashedRequest.hash) {
                    writeProblem(
                        response,
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "request.idempotency_payload_mismatch",
                        "This Idempotency-Key was already used with a different request payload",
                    )
                } else {
                    replay(response, begin.response)
                }
            }

            IdempotencyBeginResult.Began -> {
                processAndStore(hashedRequest.request, response, filterChain, scope)
            }
        }
    }

    private fun hashRequest(request: HttpServletRequest): HashedRequest? {
        if (request.isMultipart()) {
            return parseParts(request)?.let { HashedRequest(request, MultipartRequestHasher.sha256(it)) }
        }

        val bodyBytes = request.inputStream.readBytes()
        return HashedRequest(CachedBodyHttpServletRequest(request, bodyBytes), sha256(bodyBytes))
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
            .filter { it.lowercase() !in NON_REPLAYABLE_HEADERS }
            .associateWith { response.getHeaders(it).toList() }

    private fun writeProblem(
        response: HttpServletResponse,
        status: HttpStatus,
        code: String,
        detail: String,
    ) {
        val body = problems.of(status, detail, code)
        response.status = status.value()
        response.contentType = PROBLEM_JSON
        objectMapper.writeValue(response.writer, body)
    }

    private fun currentPrincipalSubject(): String =
        (SecurityContextHolder.getContext().authentication?.principal as? AppPrincipal)?.subject ?: "anonymous"

    private fun endpointId(handlerMethod: HandlerMethod): String {
        val method = handlerMethod.method
        return "${method.declaringClass.name}#${method.name}"
    }

    private fun requiresIdempotencyKey(handlerMethod: HandlerMethod): Boolean =
        handlerMethod.getMethodAnnotation(RequiresIdempotencyKey::class.java) != null ||
            handlerMethod.beanType.isAnnotationPresent(RequiresIdempotencyKey::class.java)

    private fun resolveHandlerMethod(request: HttpServletRequest): HandlerMethod? =
        runCatching { handlerMapping.getHandler(request)?.handler as? HandlerMethod }.getOrNull()

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return Base64.getEncoder().encodeToString(digest)
    }
}

private data class HashedRequest(
    val request: HttpServletRequest,
    val hash: String,
)

private fun HttpServletRequest.isMultipart(): Boolean =
    contentType
        ?.substringBefore(';')
        ?.trim()
        ?.startsWith("multipart/", ignoreCase = true) == true

private object MultipartRequestHasher {
    fun sha256(parts: Collection<Part>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.updateInt(parts.size)
        parts.forEach { part ->
            digest.updateString(part.name)
            digest.updateString(part.submittedFileName)
            digest.updateString(part.contentType)
            digest.updateLong(part.size)
            part.inputStream.use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var bytesRead = input.read(buffer)
                while (bytesRead >= 0) {
                    digest.update(buffer, 0, bytesRead)
                    bytesRead = input.read(buffer)
                }
            }
        }
        return Base64.getEncoder().encodeToString(digest.digest())
    }

    private fun MessageDigest.updateString(value: String?) {
        if (value == null) {
            updateInt(-1)
            return
        }
        val bytes = value.toByteArray(Charsets.UTF_8)
        updateInt(bytes.size)
        update(bytes)
    }

    private fun MessageDigest.updateInt(value: Int) {
        update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(value).array())
    }

    private fun MessageDigest.updateLong(value: Long) {
        update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(value).array())
    }
}
