package hu.gergoimre.platform.examples.multitenant

import hu.gergoimre.platform.core.security.Permission
import hu.gergoimre.platform.security.authz.PermissionSet
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** This app's own permission catalogue — every platform-security-checked authority this app uses. */
enum class AppPermission(
    override val authority: String,
) : Permission {
    NOTES_READ("app:notes:read"),
}

@Configuration
class AppPermissionsConfiguration {
    @Bean
    fun appPermissions(): PermissionSet = PermissionSet(AppPermission.entries)
}
