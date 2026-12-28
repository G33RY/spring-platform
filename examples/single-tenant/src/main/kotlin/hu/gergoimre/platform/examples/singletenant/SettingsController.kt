package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.security.authz.HasAuthority
import hu.gergoimre.platform.web.etag.ETagSupport
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.atomic.AtomicReference

/**
 * Demonstrates ETagSupport's If-Match optimistic-locking pattern - see
 * docs/guides/etag.md. An in-memory "settings" resource with a version counter stands
 * in for a real, database-backed one.
 */
@RestController
@RequestMapping("/api/v1")
class SettingsController {
    private val settings = AtomicReference(Settings(version = 1, message = "Welcome"))

    @GetMapping("/settings")
    @HasAuthority("app:settings:manage")
    fun get(): ResponseEntity<SettingsResponse> {
        val current = settings.get()
        return ResponseEntity
            .ok()
            .header(HttpHeaders.ETAG, ETagSupport.toETag(current.version))
            .body(SettingsResponse(current.message))
    }

    @PutMapping("/settings")
    @HasAuthority("app:settings:manage")
    fun update(
        @RequestBody request: UpdateSettingsRequest,
        httpRequest: HttpServletRequest,
    ): SettingsResponse {
        while (true) {
            val current = settings.get()
            // required: a write without If-Match is a 428, never a blind overwrite.
            ETagSupport.requireIfMatch(httpRequest, current.version, required = true)
            val updated = Settings(version = current.version + 1, message = request.message)
            if (settings.compareAndSet(current, updated)) {
                return SettingsResponse(updated.message)
            }
            // Another writer won the race between our read and our write - requireIfMatch
            // on the next loop iteration sees the new version and throws
            // ETagMismatchException, the same 409 a sequential stale write gets.
        }
    }
}

private data class Settings(
    val version: Long,
    val message: String,
)

data class SettingsResponse(
    val message: String,
)

data class UpdateSettingsRequest(
    val message: String,
)
