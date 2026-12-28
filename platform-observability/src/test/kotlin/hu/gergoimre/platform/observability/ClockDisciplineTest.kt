package hu.gergoimre.platform.observability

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
 * The clock rule, enforced against compiled bytecode. The two sanctioned exceptions are
 * [hu.gergoimre.platform.observability.time.PlatformClockAutoConfiguration] (the one
 * production file allowed to construct a system clock) and this module's own
 * testFixtures ([hu.gergoimre.platform.observability.test.MutableClock] needs a real
 * delegate to start from). See platform-core's `GateAlignmentTest` for the proof that
 * detekt's `ForbiddenMethodCall` forbids the same signatures.
 */
class ClockDisciplineTest {
    @Test
    fun `nobody outside PlatformClockAutoConfiguration or testFixtures calls the system clock`() {
        val classes =
            ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("hu.gergoimre.platform")

        val rule =
            noClasses()
                .that()
                .resideOutsideOfPackage("hu.gergoimre.platform.observability.time..")
                .and()
                .resideOutsideOfPackage("hu.gergoimre.platform.observability.test..")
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
}
