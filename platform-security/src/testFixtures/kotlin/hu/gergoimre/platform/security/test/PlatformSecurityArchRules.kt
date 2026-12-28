package hu.gergoimre.platform.security.test

import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.springframework.security.access.prepost.PostAuthorize
import org.springframework.security.access.prepost.PreAuthorize

/**
 * Reusable ArchUnit rules a consuming project runs against ITS OWN compiled classes,
 * e.g.:
 * ```kotlin
 * val classes = ClassFileImporter().importPackages("com.acme.myapp")
 * PlatformSecurityArchRules.jwtStaysAtTheEdge.check(classes)
 * ```
 * Both rules match by package-segment naming CONVENTION, the same one this library
 * itself follows: put edge-specific code (`JwtDecoder`/`BearerTokenResolver`/principal
 * converter configuration) in a package with an `edge` segment
 * (`hu.gergoimre.platform.security.edge`), and keep `@HasAuthority` the only
 * authorization annotation used outside a package with an `authz` segment
 * (`hu.gergoimre.platform.security.authz`).
 */
object PlatformSecurityArchRules {
    /** Only a package named `*.edge.*` may depend on spring-security-oauth2 types — the seam the whole edge-swap design rests on. */
    val jwtStaysAtTheEdge: ArchRule =
        noClasses()
            .that()
            .resideOutsideOfPackage("..edge..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("org.springframework.security.oauth2..")
            .because("only the edge adapter may know how callers authenticate")

    /** Raw `@PreAuthorize`/`@PostAuthorize` bypass the boot-time authority-catalogue check `@HasAuthority` gets. */
    val noRawPreAuthorize: ArchRule =
        noClasses()
            .that()
            .resideOutsideOfPackage("..authz..")
            .should()
            .dependOnClassesThat()
            .areAssignableTo(PreAuthorize::class.java)
            .orShould()
            .dependOnClassesThat()
            .areAssignableTo(PostAuthorize::class.java)
            .because("use @HasAuthority; a free-form expression bypasses the catalogue check")
}
