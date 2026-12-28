package hu.gergoimre.platform.security.authz

import hu.gergoimre.platform.core.security.Permission
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.AnnotationUtils
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping

/**
 * Collects every module's [PermissionSet] and validates the system's authorities at
 * boot, before readiness — [ApplicationRunner] beans run before the application is
 * marked ready to accept traffic, so a failing check here never serves a single
 * request:
 *
 * 1. Every authority referenced by `role_permissions` must be declared by some module
 *    — an unknown one is a typo or a deleted permission.
 * 2. Every [HasAuthority] on a mapped endpoint must be declared too — a misspelled or
 *    deleted authority stops the process rather than becoming a silent 403.
 *
 * The reverse — a declared permission no role currently grants — is deliberately NOT
 * checked: roles are composed in an admin screen after deploy, so an ungranted
 * permission is a normal, expected state for a newly added permission.
 */
class PermissionRegistry(
    sets: List<PermissionSet>,
    private val roleAuthorityReader: RoleAuthorityReader,
    private val handlerMapping: RequestMappingHandlerMapping,
) : ApplicationRunner {
    val known: Map<String, Permission> = sets.flatMap { it.permissions }.associateBy { it.authority }

    override fun run(args: ApplicationArguments) {
        val unknownRoleAuthorities = roleAuthorityReader.allGrantedAuthorities() - known.keys
        check(unknownRoleAuthorities.isEmpty()) {
            "Unknown authorities in role_permissions: $unknownRoleAuthorities"
        }

        val undeclaredEndpointAuthorities = requiredEndpointAuthorities() - known.keys
        check(undeclaredEndpointAuthorities.isEmpty()) {
            "Endpoints require undeclared authorities: $undeclaredEndpointAuthorities"
        }
    }

    private fun requiredEndpointAuthorities(): Set<String> =
        handlerMapping.handlerMethods.values
            .mapNotNull { handlerMethod ->
                handlerMethod.getMethodAnnotation(HasAuthority::class.java)
                    ?: AnnotationUtils.findAnnotation(handlerMethod.beanType, HasAuthority::class.java)
            }.map { it.value }
            .toSet()
}
