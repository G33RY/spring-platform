package hu.gergoimre.platform.web.idempotency

import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * Wraps a non-multipart [request] so [body] can be read again after
 * [IdempotencyKeyFilter] consumes the original stream to compute the idempotency hash.
 * Spring's own `ContentCachingRequestWrapper` only caches bytes as downstream reads them.
 */
internal class CachedBodyHttpServletRequest(
    request: HttpServletRequest,
    private val body: ByteArray,
) : HttpServletRequestWrapper(request) {
    override fun getInputStream(): ServletInputStream = CachedBodyServletInputStream(body)

    override fun getReader(): BufferedReader {
        val encoding = characterEncoding ?: StandardCharsets.UTF_8.name()
        return BufferedReader(InputStreamReader(ByteArrayInputStream(body), encoding))
    }

    private class CachedBodyServletInputStream(
        body: ByteArray,
    ) : ServletInputStream() {
        private val delegate = ByteArrayInputStream(body)

        override fun read(): Int = delegate.read()

        override fun isFinished(): Boolean = delegate.available() == 0

        override fun isReady(): Boolean = true

        override fun setReadListener(readListener: ReadListener?) {
            // Synchronous only - this filter never uses async I/O.
        }
    }
}
