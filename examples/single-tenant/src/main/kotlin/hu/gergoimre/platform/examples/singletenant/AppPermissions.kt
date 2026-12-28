package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.core.security.Permission
import hu.gergoimre.platform.security.authz.PermissionSet
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** This app's own permission catalogue — every platform-security-checked authority this app uses. */
enum class AppPermission(
    override val authority: String,
) : Permission {
    GREETING_READ("app:greeting:read"),
    ORDERS_CHARGE("app:orders:charge"),
    SETTINGS_MANAGE("app:settings:manage"),
}

@Configuration
class AppPermissionsConfiguration {
    @Bean
    fun appPermissions(): PermissionSet = PermissionSet(AppPermission.entries)
}
