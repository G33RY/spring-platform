# 09. Tests

**Step 9 of 14.** This page sets up the integration test base, the architecture and coverage tests, and the shape of every endpoint and job test.

**`test/.../IntegrationTest.kt`** — base for every Spring test

```kotlin
package {{pkg}}

import hu.gergoimre.platform.observability.test.MutableClock
import hu.gergoimre.platform.security.edge.LocalTokenMinter
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.testcontainers.postgresql.PostgreSQLContainer
import {{pkg}}.platform.jobs.JobRunner
import {{pkg}}.platform.jobs.JobStatus
import {{pkg}}.platform.jobs.ScheduledJob

@SpringBootTest(properties = ["spring.flyway.enabled=true"])
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(IntegrationTest.TestClock::class)   // a nested @TestConfiguration in an ABSTRACT base is never auto-detected
@Suppress("UnnecessaryAbstractClass") // abstract so JUnit never runs the base itself
abstract class IntegrationTest {
    @Autowired lateinit var mvc: MockMvcTester
    @Autowired lateinit var clock: MutableClock
    @Autowired lateinit var minter: LocalTokenMinter
    @Autowired lateinit var jobs: JobRunner

    fun bearer(email: String) = "Bearer ${minter.mintForHuman(email)}"

    /** Runs a job exactly as the scheduler would (lock, job_run row, timeout), but now. */
    fun runJob(job: ScheduledJob): JobStatus? = jobs.run(job)

    @TestConfiguration
    class TestClock { @Bean @Primary fun mutableClock(): MutableClock = MutableClock() }

    companion object {
        // One container for the whole test JVM, started here rather than by @Testcontainers/@Container:
        // those stop it after each test class, while Spring's cached context still points at it.
        @ServiceConnection @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:18-alpine")
            .withUsername("app_owner").withPassword("app_owner")
            .apply { start() }
    }
}
```

Use unique subjects per test (`"admin-${UUID.randomUUID()}@test"`); reusing fixed subjects across tests makes tenant resolution flaky. Test users are inserted by each test through the repository (`grantRole`) — never through `spring-security-test`'s `jwt()`, which bypasses the library's converter and `PrincipalDirectory`. `app.jobs.enabled: false` ([§3](03-configuration.md)) keeps the scheduler off in tests, so a job only runs when a test calls `runJob`.

**`test/.../ArchitectureTest.kt`**

```kotlin
package {{pkg}}

import hu.gergoimre.platform.security.test.PlatformSecurityArchRules
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.springframework.context.annotation.Profile
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime

@AnalyzeClasses(packagesOf = [{{App}}Application::class], importOptions = [ImportOption.DoNotIncludeTests::class])
class ArchitectureTest {
    @ArchTest val jwtStaysAtTheEdge: ArchRule = PlatformSecurityArchRules.jwtStaysAtTheEdge
    @ArchTest val noRawPreAuthorize: ArchRule = PlatformSecurityArchRules.noRawPreAuthorize

    @ArchTest val noSystemClock: ArchRule = noClasses().should().callMethod(Instant::class.java, "now")
        .orShould().callMethod(LocalDate::class.java, "now").orShould().callMethod(LocalDateTime::class.java, "now")
        .orShould().callMethod(OffsetDateTime::class.java, "now").orShould().callMethod(ZonedDateTime::class.java, "now")
        .orShould().callMethod(System::class.java, "currentTimeMillis").orShould().callMethod(Clock::class.java, "systemUTC")
        .orShould().callMethod(Clock::class.java, "systemDefaultZone")
        .because("time comes from the injected Clock")

    @ArchTest val sqlOnlyInRepositories: ArchRule = noClasses()
        .that().resideOutsideOfPackages("..internal..", "..platform..", "..generated..")
        .should().dependOnClassesThat().resideInAPackage("org.jooq..")

    @ArchTest val schedulingOnlyInPlatformJobs: ArchRule = noClasses().that().resideOutsideOfPackage("..platform.jobs..")
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework.scheduling..")
        .because("background work is a ScheduledJob run by JobRunner (§8)")

    @ArchTest val controllersInWeb: ArchRule = classes().that().areAnnotatedWith(RestController::class.java)
        .and().areNotAnnotatedWith(Profile::class.java)   // DevTokenController
        .should().resideInAPackage("..web..")
}
```

**`test/.../ModularityTest.kt · GateAlignmentTest.kt · SecurityCoverageTest.kt`**

```kotlin
class ModularityTest {
    private val modules = org.springframework.modulith.core.ApplicationModules.of({{App}}Application::class.java)
    @Test fun `modules respect boundaries`() { modules.verify() }
    @Test fun `document`() { org.springframework.modulith.docs.Documenter(modules).writeDocumentation() }
}

/** The detekt ForbiddenMethodCall list and the ArchUnit noSystemClock rule must name the same methods. */
class GateAlignmentTest {
    @Test fun `detekt and archunit forbid the same clock calls`() {
        val yaml = File("config/detekt/detekt.yml").readText()
        listOf(
            "java.time.Instant.now()", "java.time.LocalDate.now()", "java.time.LocalDateTime.now()", "java.time.OffsetDateTime.now()",
            "java.time.ZonedDateTime.now()", "java.lang.System.currentTimeMillis()", "java.time.Clock.systemUTC()",
            "java.time.Clock.systemDefaultZone()",
        ).forEach { yaml shouldContain it }
    }
}

/** Every request-mapped handler outside the dev-token paths and actuator carries @HasAuthority. */
class SecurityCoverageTest : IntegrationTest() {
    @Autowired lateinit var mapping: org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
    @Test fun `every endpoint is authorized`() {
        val unguarded = mapping.handlerMethods.filter { (info, m) ->
            info.pathPatternsCondition!!.patternValues.none { it.startsWith("/dev/") || it.startsWith("/error") } &&
            m.getMethodAnnotation(HasAuthority::class.java) == null && m.beanType.getAnnotation(HasAuthority::class.java) == null
        }
        unguarded.shouldBeEmpty()
    }
}
```

**`test/.../account/AccountApiTest.kt`** — the shape of every endpoint test

```kotlin
class AccountApiTest : IntegrationTest() {
    @Autowired lateinit var repository: AccountRepository

    @BeforeEach fun user() = repository.grantRole("admin@test", "admin")

    @Test fun `create returns 201 and replays on the same idempotency key`() {
        val key = UUID.randomUUID().toString()
        val first = mvc.post().uri("/api/v1/accounts").header("Authorization", bearer("admin@test")).header("Idempotency-Key", key)
            .contentType(MediaType.APPLICATION_JSON).content("""{"email":"a@x.io","displayName":"A"}""").exchange()
        first.assertThat().hasStatus(201)
        val replay = mvc.post().uri("/api/v1/accounts").header("Authorization", bearer("admin@test")).header("Idempotency-Key", key)
            .contentType(MediaType.APPLICATION_JSON).content("""{"email":"a@x.io","displayName":"A"}""").exchange()
        replay.assertThat().hasStatus(201).bodyJson().isEqualTo(first.response.contentAsString)
    }

    @Test fun `member cannot create`() {
        repository.grantRole("m@test", "member")
        mvc.post().uri("/api/v1/accounts").header("Authorization", bearer("m@test")).header("Idempotency-Key", "k")
            .contentType(MediaType.APPLICATION_JSON).content("""{"email":"b@x.io","displayName":"B"}""").exchange()
            .assertThat().hasStatus(403).bodyJson().extractingPath("$.code").isEqualTo("auth.forbidden")
    }

    @Test fun `unknown id is a problem detail`() {
        mvc.get().uri("/api/v1/accounts/${UUID.randomUUID()}").header("Authorization", bearer("admin@test")).exchange()
            .assertThat().hasStatus(404).bodyJson().extractingPath("$.code").isEqualTo("account.not_found")
    }

    @Test fun `rename needs the current ETag in If-Match`() {
        val id = create("r-${UUID.randomUUID()}@x.io")
        val etag = mvc.get().uri("/api/v1/accounts/$id").header("Authorization", bearer("admin@test")).exchange()
            .response.getHeader("ETag")!!
        fun rename(ifMatch: String?) = mvc.patch().uri("/api/v1/accounts/$id").header("Authorization", bearer("admin@test"))
            .apply { if (ifMatch != null) header("If-Match", ifMatch) }
            .contentType(MediaType.APPLICATION_JSON).content("""{"displayName":"B"}""").exchange()

        rename(null).assertThat().hasStatus(428)
        rename(etag).assertThat().hasStatus(200).bodyJson().extractingPath("$.displayName").isEqualTo("B")
        rename(etag).assertThat().hasStatus(409)   // the first rename moved the version on
    }

    @Test fun `lists accounts a page at a time`() {
        repeat(3) { create("p-${UUID.randomUUID()}@x.io") }
        val first = mvc.get().uri("/api/v1/accounts?size=2").header("Authorization", bearer("admin@test")).exchange()
        first.assertThat().hasStatus(200).bodyJson().extractingPath("$.items.length()").isEqualTo(2)
        val cursor = JsonPath.read<String>(first.response.contentAsString, "$.nextCursor")
        mvc.get().uri("/api/v1/accounts?size=2&cursor={cursor}", cursor).header("Authorization", bearer("admin@test")).exchange()
            .assertThat().hasStatus(200)
        mvc.get().uri("/api/v1/accounts?cursor=tampered").header("Authorization", bearer("admin@test")).exchange()
            .assertThat().hasStatus(400).bodyJson().extractingPath("$.code").isEqualTo("paging.invalid_cursor")
    }

    private fun create(email: String): String {
        val response = mvc.post().uri("/api/v1/accounts").header("Authorization", bearer("admin@test"))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content("""{"email":"$email","displayName":"A"}""").exchange()
        return JsonPath.read(response.response.contentAsString, "$.id")
    }
}
```

**`test/.../account/SendWelcomeEmailsJobTest.kt`** — the shape of every retry test

```kotlin
class SendWelcomeEmailsJobTest : IntegrationTest() {
    @Autowired lateinit var accounts: AccountService
    @Autowired lateinit var emails: WelcomeEmailRepository
    @Autowired lateinit var alerts: RetryAlerts
    @Autowired lateinit var dsl: DSLContext

    @Test fun `a send that keeps failing backs off, then ends FAILED after the last attempt`() {
        val mailer = mockk<Mailer> { every { send(any(), any(), any()) } throws MailDeliveryException("provider down") }
        val job = SendWelcomeEmailsJob(emails, mailer, alerts, clock)
        val address = "welcome-${UUID.randomUUID()}@test"
        val account = accounts.create(address, "W", createdBy = "test")

        runJob(job) shouldBe JobStatus.SUCCEEDED   // the run succeeds; the send failed and waits 30 s
        runJob(job)                                // not due yet
        verify(exactly = 1) { mailer.send(address, any(), any()) }

        val retry = SendWelcomeEmailsJob.RETRY
        for (attempt in 1 until retry.maxAttempts) {
            clock.advance(retry.delayAfter(attempt)!!)
            runJob(job)
        }
        verify(exactly = retry.maxAttempts) { mailer.send(address, any(), any()) }
        dsl.fetchValue(WELCOME_EMAILS.STATUS, WELCOME_EMAILS.ACCOUNT_ID.eq(account.id)) shouldBe "FAILED"
    }
}
```

The library emits `auth.unauthorized` (401) and `auth.forbidden` (403). Job logic is tested either by calling `job.run(JobContext(deadline, clock))` directly or, for the whole path (lock, `job_run` row, outcome), through `runJob`. Backoff is driven with `clock.advance(...)`: a row is only due once `next_attempt_at` has passed on the injected clock. Time-dependent logic is tested with `clock.fixedAt(...)` / `clock.advance(...)`.

The project owns `JobRunner`, `JobScheduler` and the publication archive mover, so it tests them like any other code:

**`test/.../platform/jobs/JobRunnerTest.kt`**

```kotlin
package {{pkg}}.platform.jobs

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import javax.sql.DataSource
import {{pkg}}.IntegrationTest
import {{pkg}}.platform.generated.jooq.tables.references.JOB_RUN

class JobRunnerTest : IntegrationTest() {
    @Autowired lateinit var dsl: DSLContext
    @Autowired lateinit var dataSource: DataSource
    @Autowired lateinit var runs: JobRunRepository

    @Test fun `a run that returns is recorded SUCCEEDED`() {
        val job = job { }
        runJob(job) shouldBe JobStatus.SUCCEEDED
        statusesOf(job) shouldBe listOf("SUCCEEDED")
    }

    @Test fun `a run that throws is recorded FAILED with its error`() {
        val job = job { error("boom") }
        runJob(job) shouldBe JobStatus.FAILED
        dsl.fetchValue(JOB_RUN.ERROR, JOB_RUN.JOB_NAME.eq(job.name))!! shouldContain "boom"
    }

    @Test fun `a run past its timeout is interrupted and recorded TIMED_OUT`() {
        val job = job(timeout = Duration.ofMillis(200)) { CountDownLatch(1).await() }   // blocks until interrupted
        runJob(job) shouldBe JobStatus.TIMED_OUT
    }

    @Test fun `checkDeadline ends a run that is out of time`() {
        val job = job { context ->
            clock.advance(Duration.ofMinutes(1))
            context.checkDeadline()
        }
        runJob(job) shouldBe JobStatus.TIMED_OUT
    }

    @Test fun `a run is skipped while another instance holds the job's lock`() {
        val job = job { }
        dataSource.connection.use { other ->
            other.autoCommit = false
            runs.tryLock(other, job.name) shouldBe true
            runJob(job) shouldBe null
            other.rollback()
        }
        runJob(job) shouldBe JobStatus.SUCCEEDED
    }

    @Test fun `a RUNNING row left by a dead process becomes ABORTED`() {
        val job = job { }
        runs.start(UUID.randomUUID(), job.name, "dead-node", clock.instant(), clock.instant().plus(job.timeout))
        runJob(job) shouldBe JobStatus.SUCCEEDED
        statusesOf(job).sorted() shouldBe listOf("ABORTED", "SUCCEEDED")
    }

    private fun statusesOf(job: ScheduledJob) = dsl.fetchValues(JOB_RUN.STATUS, JOB_RUN.JOB_NAME.eq(job.name)).filterNotNull()

    private fun job(timeout: Duration = Duration.ofSeconds(5), body: (JobContext) -> Unit): ScheduledJob {
        val jobName = "test.${UUID.randomUUID()}"
        return object : ScheduledJob {
            override val name = jobName
            override val schedule = JobSchedule.FixedDelay(Duration.ofMinutes(1))
            override val timeout = timeout
            override fun run(context: JobContext) = body(context)
        }
    }
}
```

**`test/.../platform/jobs/JobSchedulerTest.kt`**

```kotlin
package {{pkg}}.platform.jobs

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.scheduling.config.ScheduledTaskRegistrar
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

class JobSchedulerTest {
    private val runner = mockk<JobRunner>(relaxed = true)
    private val clock = Clock.fixed(Instant.EPOCH, ZoneId.of("Europe/Budapest"))

    @Test fun `every job gets its trigger, and the trigger runs it through JobRunner`() {
        val nightly = job("a.nightly", JobSchedule.Cron("0 0 2 * * *"))
        val drain = job("a.drain", JobSchedule.FixedDelay(Duration.ofSeconds(30)))
        val registrar = ScheduledTaskRegistrar()

        JobScheduler(listOf(nightly, drain), runner, clock).configureTasks(registrar)

        registrar.cronTaskList.single().expression shouldBe "0 0 2 * * *"
        registrar.fixedDelayTaskList.single().intervalDuration shouldBe Duration.ofSeconds(30)
        registrar.fixedDelayTaskList.single().runnable.run()
        verify { runner.track(nightly); runner.track(drain); runner.run(drain) }
    }

    @Test fun `two jobs with the same name are refused at startup`() {
        val jobs = listOf(job("a.same", JobSchedule.Cron("0 0 2 * * *")), job("a.same", JobSchedule.Cron("0 0 3 * * *")))
        shouldThrow<IllegalArgumentException> { JobScheduler(jobs, runner, clock).configureTasks(ScheduledTaskRegistrar()) }
    }

    private fun job(jobName: String, jobSchedule: JobSchedule) = object : ScheduledJob {
        override val name = jobName
        override val schedule = jobSchedule
        override val timeout: Duration = Duration.ofMinutes(1)
        override fun run(context: JobContext) = Unit
    }
}
```

**`test/.../platform/events/ColdStoreArchivedPublicationsJobTest.kt`**

```kotlin
package {{pkg}}.platform.events

import io.kotest.matchers.shouldBe
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import {{pkg}}.IntegrationTest
import {{pkg}}.platform.generated.jooq.tables.references.EVENT_PUBLICATION_ARCHIVE
import {{pkg}}.platform.generated.jooq.tables.references.EVENT_PUBLICATION_COLD
import {{pkg}}.platform.jobs.JobStatus

class ColdStoreArchivedPublicationsJobTest : IntegrationTest() {
    @Autowired lateinit var dsl: DSLContext
    @Autowired lateinit var archive: PublicationArchiveRepository

    @Test fun `moves completed publications older than 30 days to the cold table, and nothing else`() {
        val monthAgo = clock.instant().minus(Duration.ofDays(31))
        val completed = archived("COMPLETED", monthAgo)
        val abandoned = archived("ABANDONED", monthAgo)
        val recent = archived("COMPLETED", clock.instant())

        runJob(ColdStoreArchivedPublicationsJob(archive, clock)) shouldBe JobStatus.SUCCEEDED

        dsl.fetchExists(EVENT_PUBLICATION_COLD, EVENT_PUBLICATION_COLD.ID.eq(completed)) shouldBe true
        stillArchived(completed) shouldBe false
        stillArchived(abandoned) shouldBe true
        stillArchived(recent) shouldBe true
    }

    private fun stillArchived(id: UUID) = dsl.fetchExists(EVENT_PUBLICATION_ARCHIVE, EVENT_PUBLICATION_ARCHIVE.ID.eq(id))

    private fun archived(status: String, completedAt: Instant): UUID {
        val id = UUID.randomUUID()
        val at = completedAt.atOffset(ZoneOffset.UTC)
        dsl.insertInto(EVENT_PUBLICATION_ARCHIVE)
            .set(EVENT_PUBLICATION_ARCHIVE.ID, id).set(EVENT_PUBLICATION_ARCHIVE.LISTENER_ID, "test.listener")
            .set(EVENT_PUBLICATION_ARCHIVE.EVENT_TYPE, "test.Event").set(EVENT_PUBLICATION_ARCHIVE.SERIALIZED_EVENT, "{}")
            .set(EVENT_PUBLICATION_ARCHIVE.PUBLICATION_DATE, at).set(EVENT_PUBLICATION_ARCHIVE.COMPLETION_DATE, at)
            .set(EVENT_PUBLICATION_ARCHIVE.STATUS, status)
            .execute()
        return id
    }
}
```

## Next steps

- [10. CI](10-ci.md): the GitHub Actions workflow, dependency locking and Dependabot.
- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [Test your application](../testing.md): the library's own fixtures and test patterns.
