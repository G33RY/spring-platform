package hu.gergoimre.platform.security.authz

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.core.annotation.AnnotationTemplateExpressionDefaults

/** Enables `"{value}"` substitution in [HasAuthority]. The only wiring the annotation needs. */
@Configuration
@EnableMethodSecurity
class MethodSecurityConfiguration {
    @Bean
    fun templateDefaults(): AnnotationTemplateExpressionDefaults = AnnotationTemplateExpressionDefaults()
}
