package hu.gergoimre.platform.examples.multitenant

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.security.authz.HasAuthority
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Demonstrates the tenant pattern: this library has no tenant concept, so this app
 * derives [AppPrincipal.tenantId] itself and uses it to scope data access — the same
 * shape a real per-tenant repository query would follow.
 */
@RestController
@RequestMapping("/api/v1")
class NotesController(
    private val notes: TenantNotesRepository,
) {
    @GetMapping("/notes")
    @HasAuthority("app:notes:read")
    fun notes(principal: AppPrincipal): NotesResponse = NotesResponse(notes.findAllFor(principal.tenantId))
}

data class NotesResponse(
    val notes: List<String>,
)
