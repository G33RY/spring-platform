package hu.gergoimre.platform.core

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The clock rule, enforced against compiled bytecode: nothing in this module's main
 * sources may reach around an injected [Clock] and call one of the no-argument `now()`
 * overloads or construct a system clock directly. Detekt's `ForbiddenMethodCall` (only
 * accurate under type resolution) catches the same signatures at the source level — see
 * [GateAlignmentTest], which proves the two gates agree. The one production file allowed
 * to construct a system clock is platform-observability's `PlatformClockAutoConfiguration`,
 * which has no equivalent in this module.
 */
class ClockDisciplineTest {
    @Test
    fun `nobody calls the system clock`() {
        val classes =
            ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("hu.gergoimre.platform")

        val rule =
            noClasses()
                .should()
                .callMethod(Instant::class.java, "now")
                .orShould()
                .callMethod(LocalDate::class.java, "now")
                .orShould()
                .callMethod(LocalDateTime::class.java, "now")
                .orShould()
                .callMethod(ZonedDateTime::class.java, "now")
                .orShould()
                .callMethod(OffsetDateTime::class.java, "now")
                .orShould()
                .callMethod(System::class.java, "currentTimeMillis")
                .orShould()
                .callMethod(System::class.java, "nanoTime")
                .orShould()
                .callMethod(Clock::class.java, "systemUTC")
                .orShould()
                .callMethod(Clock::class.java, "systemDefaultZone")
                .orShould()
                .callMethod(Clock::class.java, "system", ZoneId::class.java)
                .because("all time comes from the injected Clock")

        rule.check(classes)
    }

    companion object {
        // Kept in lockstep with config/detekt/detekt.yml's ForbiddenMethodCall list —
        // see GateAlignmentTest. Full signatures, on purpose: 'Instant.now' without the
        // parens would also forbid the legal Instant.now(clock) overload.
        val FORBIDDEN_SIGNATURES: Set<String> =
            setOf(
                "java.time.Instant.now()",
                "java.time.LocalDate.now()",
                "java.time.LocalDateTime.now()",
                "java.time.ZonedDateTime.now()",
                "java.time.OffsetDateTime.now()",
                "java.lang.System.currentTimeMillis()",
                "java.lang.System.nanoTime()",
                "java.time.Clock.systemUTC()",
                "java.time.Clock.systemDefaultZone()",
                "java.time.Clock.system(java.time.ZoneId)",
            )
    }
}
