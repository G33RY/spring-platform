package hu.gergoimre.platform.security.authz

import org.springframework.security.access.prepost.PreAuthorize

/**
 * THE one authorization annotation: Spring Security's templated meta-annotation
 * (6.3+). `{value}` is substituted from the attribute, so
 * `@HasAuthority("iam:account:create")` IS `@PreAuthorize("hasAuthority('iam:account:create')")` —
 * the framework's own evaluator, no custom manager, no SpEL at call sites. Requires the
 * [MethodSecurityConfiguration.templateDefaults] bean, which this module auto-configures.
 *
 * The argument is a plain authority string, not a typed [hu.gergoimre.platform.core.security.Permission]
 * reference — a Java/Kotlin annotation attribute cannot be an interface type, so a
 * compile-time-typed annotation cannot exist. Safety instead comes from
 * [PermissionRegistry], which checks every `@HasAuthority` on every mapped endpoint
 * against the declared module catalogues at boot, before readiness.
 */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@PreAuthorize("hasAuthority('{value}')")
annotation class HasAuthority(
    val value: String,
)
