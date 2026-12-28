package hu.gergoimre.platform.security.test

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import org.junit.jupiter.api.Test

/** The library must pass its own rules, not merely define them. */
class PlatformSecurityArchRulesTest {
    private val classes =
        ClassFileImporter()
            .withImportOption(ImportOption.DoNotIncludeTests())
            .withImportOption { !it.contains("/testFixtures/") && !it.contains("-test-fixtures.jar") }
            .importPackages("hu.gergoimre.platform.security")

    @Test
    fun `no JWT type leaks outside the edge package`() {
        PlatformSecurityArchRules.jwtStaysAtTheEdge.check(classes)
    }

    @Test
    fun `no raw PreAuthorize outside the authz package`() {
        PlatformSecurityArchRules.noRawPreAuthorize.check(classes)
    }
}
