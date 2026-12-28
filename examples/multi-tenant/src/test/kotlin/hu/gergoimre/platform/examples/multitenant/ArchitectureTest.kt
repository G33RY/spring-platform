package hu.gergoimre.platform.examples.multitenant

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import hu.gergoimre.platform.security.test.PlatformSecurityArchRules
import org.junit.jupiter.api.Test

/** The pattern a consuming project follows: run the published rules over its own classes. */
class ArchitectureTest {
    private val classes =
        ClassFileImporter()
            .withImportOption(ImportOption.DoNotIncludeTests())
            .importPackages("hu.gergoimre.platform.examples.multitenant")

    @Test
    fun `no JWT type leaks outside an edge package`() {
        PlatformSecurityArchRules.jwtStaysAtTheEdge.check(classes)
    }

    @Test
    fun `no raw PreAuthorize outside an authz package`() {
        PlatformSecurityArchRules.noRawPreAuthorize.check(classes)
    }
}
