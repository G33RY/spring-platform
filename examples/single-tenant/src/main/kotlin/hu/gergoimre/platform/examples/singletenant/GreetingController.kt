package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.security.authz.HasAuthority
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** The app's one endpoint — no tenant concept anywhere, single-tenant shape. */
@RestController
@RequestMapping("/api/v1")
class GreetingController {
    @GetMapping("/greeting")
    @HasAuthority("app:greeting:read")
    fun greeting(principal: AppPrincipal): GreetingResponse = GreetingResponse("Hello, ${principal.subject}")
}

data class GreetingResponse(
    val message: String,
)
