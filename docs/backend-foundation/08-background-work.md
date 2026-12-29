# 08. Background work

**Step 8 of 14.** This page sets up scheduled jobs, work retried from the database, and the alerts for both.

Three mechanisms, each with one job:

| Need | Mechanism |
|---|---|
| Something must happen on a schedule (a nightly run, draining a queue every 30 s) | a `ScheduledJob`, run by `JobRunner` on Spring's scheduler |
| A piece of work can fail and must be retried (an email, a webhook, a call to a tax authority) | a row with a state, an attempt count and a `next_attempt_at`, worked through by a job |
| Another module must react reliably to a fact | a domain event through Modulith's JDBC registry ([§7](07-events.md)) |

## Jobs

Spring's scheduler fires the trigger; `JobRunner` makes the run safe:

- **One at a time across instances.** Before running, it takes a Postgres advisory lock named after the job on a connection of its own, inside a transaction it rolls back afterwards. Another instance that fires the same trigger finds the lock taken and skips that run. The lock is released whenever that transaction ends, including when the process dies, so a crash never leaves a job locked.
- **Recorded.** Every run is a `job_run` row: `RUNNING` with a deadline, then `SUCCEEDED`, `FAILED`, `TIMED_OUT` or `ABORTED`. A `RUNNING` row found by the next holder of the lock belonged to a process that died mid-run; it becomes `ABORTED`.
- **Time-limited.** Each job declares a `timeout`. The job calls `context.checkDeadline()` between batches and stops when it is up; at the deadline the runner also interrupts the job's thread. The lock is held until the job really stops, so two runs never overlap.
- **Alerting.** A `FAILED` or `TIMED_OUT` run is an `ERROR` log line and an `app_job_runs_total{job, outcome}` increment; `app_job_last_success_seconds{job}` says when each job last succeeded. The Prometheus rules below turn those into alerts. `ABORTED` (a deploy or crash cut a run short) is a `WARN` and does not page on its own; `JobNotSucceeding` catches a job that keeps being cut short.
- **Idempotent, by the job's own design.** A run can be cut short at any point (deadline, deploy, crash) and the next run must pick up correctly: select work by its state, not by "since the last run"; guard every update with the state you read; give every outbound call an idempotency key.

**`platform/jobs/ScheduledJob.kt`**

```kotlin
package {{pkg}}.platform.jobs

import java.time.Clock
import java.time.Duration
import java.time.Instant

/** Recurring work. JobRunner runs it; nothing else calls [run]. */
interface ScheduledJob {
    /** `<module>.<verb-noun>`, stable forever: job_run history and the cluster-wide lock are keyed by it. */
    val name: String
    val schedule: JobSchedule
    /** Upper bound for one run; keep it well under the schedule's interval. */
    val timeout: Duration
    fun run(context: JobContext)
}

sealed interface JobSchedule {
    /** Spring's six-field cron, evaluated in platform.clock.zone. */
    data class Cron(val expression: String) : JobSchedule

    /** This long between the end of one run and the start of the next; the first run starts this long after boot. */
    data class FixedDelay(val delay: Duration) : JobSchedule
}

class JobContext(val deadline: Instant, private val clock: Clock) {
    /** Call between batches: throws [JobDeadlineExceeded] once the run is out of time or interrupted. */
    fun checkDeadline() {
        if (Thread.currentThread().isInterrupted || !clock.instant().isBefore(deadline)) throw JobDeadlineExceeded(deadline)
    }
}

class JobDeadlineExceeded(deadline: Instant) : RuntimeException("Job deadline $deadline passed")

enum class JobStatus { RUNNING, SUCCEEDED, FAILED, TIMED_OUT, ABORTED }
```

**`platform/jobs/JobRunRepository.kt`**

```kotlin
package {{pkg}}.platform.jobs

import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType
import org.springframework.stereotype.Repository
import java.sql.Connection
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import {{pkg}}.platform.generated.jooq.tables.references.JOB_RUN

@Repository
class JobRunRepository(private val dsl: DSLContext) {

    /** Takes the job's advisory lock for the transaction open on [connection]; false if another session holds it. */
    fun tryLock(connection: Connection, jobName: String): Boolean =
        DSL.using(connection, SQLDialect.POSTGRES)
            .select(DSL.field("pg_try_advisory_xact_lock(hashtextextended({0}, 0))", SQLDataType.BOOLEAN, DSL.value(jobName)))
            .fetchSingle().value1() == true

    /** Only called while holding the job's lock, so a RUNNING row can only belong to a process that died mid-run. */
    fun abortRunning(jobName: String, now: Instant): Int =
        dsl.update(JOB_RUN)
            .set(JOB_RUN.STATUS, JobStatus.ABORTED.name)
            .set(JOB_RUN.FINISHED_AT, now.toDb())
            .set(JOB_RUN.ERROR, "the process running it stopped before it finished")
            .where(JOB_RUN.JOB_NAME.eq(jobName)).and(JOB_RUN.STATUS.eq(JobStatus.RUNNING.name))
            .execute()

    fun start(id: UUID, jobName: String, nodeId: String, startedAt: Instant, deadlineAt: Instant) {
        dsl.insertInto(JOB_RUN)
            .set(JOB_RUN.ID, id).set(JOB_RUN.JOB_NAME, jobName).set(JOB_RUN.NODE_ID, nodeId)
            .set(JOB_RUN.STATUS, JobStatus.RUNNING.name)
            .set(JOB_RUN.STARTED_AT, startedAt.toDb()).set(JOB_RUN.DEADLINE_AT, deadlineAt.toDb())
            .execute()
    }

    fun finish(id: UUID, status: JobStatus, finishedAt: Instant, error: String?) {
        dsl.update(JOB_RUN)
            .set(JOB_RUN.STATUS, status.name).set(JOB_RUN.FINISHED_AT, finishedAt.toDb()).set(JOB_RUN.ERROR, error)
            .where(JOB_RUN.ID.eq(id))
            .execute()
    }

    fun lastSucceededAt(jobName: String): Instant? =
        dsl.select(DSL.max(JOB_RUN.FINISHED_AT)).from(JOB_RUN)
            .where(JOB_RUN.JOB_NAME.eq(jobName)).and(JOB_RUN.STATUS.eq(JobStatus.SUCCEEDED.name))
            .fetchOne()?.value1()?.toInstant()

    private fun Instant.toDb(): OffsetDateTime = atOffset(ZoneOffset.UTC)
}
```

**`platform/jobs/JobRunner.kt`**

```kotlin
package {{pkg}}.platform.jobs

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.sql.DataSource
import {{pkg}}.platform.Ids

/** Runs a ScheduledJob at most once at a time across all instances, records it in job_run, enforces its timeout, alerts on failure. */
@Component
class JobRunner(
    private val dataSource: DataSource,
    private val runs: JobRunRepository,
    private val meters: MeterRegistry,
    private val clock: Clock,
    @Value("\${HOSTNAME:local}") private val nodeId: String,
) {
    private val log = LoggerFactory.getLogger(JobRunner::class.java)
    private val lastSuccess = ConcurrentHashMap<String, AtomicLong>()

    /** Runs [job] now and returns how the run ended, or null if another instance is running it. */
    fun run(job: ScheduledJob): JobStatus? =
        dataSource.connection.use { lockConnection ->
            lockConnection.autoCommit = false
            try {
                if (!runs.tryLock(lockConnection, job.name)) return null
                runLocked(job)
            } finally {
                lockConnection.rollback()   // ends the lock's transaction, which releases the lock
            }
        }

    /** Registers the job's last-success gauge, seeded from job_run so a restart does not look like a stalled job. */
    fun track(job: ScheduledJob) {
        lastSuccessSeconds(job.name)
    }

    private fun runLocked(job: ScheduledJob): JobStatus {
        val aborted = runs.abortRunning(job.name, clock.instant())
        if (aborted > 0) {
            log.warn("job {}: {} earlier run(s) never finished and are now ABORTED", job.name, aborted)
            count(job, JobStatus.ABORTED, aborted.toDouble())
        }
        val runId = Ids.newId(clock)
        val startedAt = clock.instant()
        val deadline = startedAt.plus(job.timeout)
        runs.start(runId, job.name, nodeId, startedAt, deadline)
        val outcome = execute(job, JobContext(deadline, clock))
        runs.finish(runId, outcome.status, clock.instant(), outcome.detail)
        count(job, outcome.status, 1.0)
        if (outcome.status == JobStatus.SUCCEEDED) {
            lastSuccessSeconds(job.name).set(clock.instant().epochSecond)
        } else {
            log.error("job {} {}: {}", job.name, outcome.status, outcome.detail, outcome.cause)
        }
        return outcome.status
    }

    @Suppress("TooGenericExceptionCaught") // whatever a job throws, Errors included, is recorded as its outcome
    private fun execute(job: ScheduledJob, context: JobContext): Outcome {
        var failure: Throwable? = null
        val worker = Thread.ofVirtual().name("job-${job.name}").start {
            try {
                job.run(context)
            } catch (e: Throwable) {
                failure = e
            }
        }
        if (!worker.join(job.timeout)) {
            log.error("job {} is still running at its {} deadline; interrupting it", job.name, job.timeout)
            worker.interrupt()
            worker.join()   // keep the lock until the job has really stopped
            return Outcome(JobStatus.TIMED_OUT, "ran past its ${job.timeout} timeout", null)
        }
        return when (val error = failure) {
            null -> Outcome(JobStatus.SUCCEEDED, null, null)
            is JobDeadlineExceeded -> Outcome(JobStatus.TIMED_OUT, error.message, null)
            else -> Outcome(JobStatus.FAILED, error.toString().take(MAX_ERROR_LENGTH), error)
        }
    }

    private fun count(job: ScheduledJob, status: JobStatus, amount: Double) =
        meters.counter("app.job.runs", "job", job.name, "outcome", status.name.lowercase()).increment(amount)

    private fun lastSuccessSeconds(jobName: String): AtomicLong =
        lastSuccess.computeIfAbsent(jobName) { name ->
            val seconds = AtomicLong(runs.lastSucceededAt(name)?.epochSecond ?: 0)
            Gauge.builder("app.job.last.success", seconds) { it.get().toDouble() }.tag("job", name).baseUnit("seconds").register(meters)
            seconds
        }

    private class Outcome(val status: JobStatus, val detail: String?, val cause: Throwable?)

    private companion object { const val MAX_ERROR_LENGTH = 2000 }
}
```

**`platform/jobs/JobScheduler.kt`**

```kotlin
package {{pkg}}.platform.jobs

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.SchedulingConfigurer
import org.springframework.scheduling.config.CronTask
import org.springframework.scheduling.config.FixedDelayTask
import org.springframework.scheduling.config.ScheduledTaskRegistrar
import org.springframework.scheduling.support.CronTrigger
import java.time.Clock

/** The only place a trigger is registered: every ScheduledJob bean, run through JobRunner. Off with app.jobs.enabled=false. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = ["app.jobs.enabled"], havingValue = "true", matchIfMissing = true)
class JobScheduler(private val jobs: List<ScheduledJob>, private val runner: JobRunner, private val clock: Clock) : SchedulingConfigurer {

    override fun configureTasks(registrar: ScheduledTaskRegistrar) {
        val duplicates = jobs.groupBy { it.name }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "ScheduledJob names must be unique, repeated: $duplicates" }
        jobs.forEach { job ->
            runner.track(job)
            val run = Runnable { runner.run(job) }
            when (val schedule = job.schedule) {
                is JobSchedule.Cron -> registrar.addCronTask(CronTask(run, CronTrigger(schedule.expression, clock.zone)))
                is JobSchedule.FixedDelay -> registrar.addFixedDelayTask(FixedDelayTask(run, schedule.delay, schedule.delay))
            }
        }
    }
}
```

`spring.threads.virtual.enabled: true` ([§3](03-configuration.md)) makes Boot's scheduler start each run on a virtual thread, so a slow job never delays another job's trigger.

## Retrying work from the database

Work that can fail is not retried in memory. It is a row in the module's own table that records where it stands, and a job works through the due rows:

| Column | Meaning |
|---|---|
| `status` | `PENDING` (to do, or to retry), then exactly one terminal state: done (`SENT`, `DELIVERED`, ...) or `FAILED` |
| `attempts` | attempts made so far |
| `next_attempt_at` | the earliest time the next attempt may run; the job selects `status = 'PENDING' AND next_attempt_at <= now` |
| `last_error` | why the last attempt failed |

After a failed attempt the job either sets `next_attempt_at = now + backoff(attempts)` and leaves the row `PENDING`, or, when the attempts are used up, sets `FAILED` and alerts through `RetryAlerts`. A `FAILED` row stays for an operator: fix the cause, then set it back to `PENDING` with `attempts = 0` to retry it.

**`platform/jobs/RetryPolicy.kt · platform/jobs/RetryAlerts.kt`**

```kotlin
package {{pkg}}.platform.jobs

import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Duration
import kotlin.math.min
import kotlin.math.pow

/** Exponential backoff with a cap and a bounded number of attempts. */
data class RetryPolicy(val maxAttempts: Int, val firstDelay: Duration, val multiplier: Double, val maxDelay: Duration) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be at least 1" }
        require(multiplier >= 1.0) { "multiplier must be at least 1" }
    }

    /** How long to wait after attempt number [attemptsMade] failed, or null when that was the last attempt. */
    fun delayAfter(attemptsMade: Int): Duration? {
        if (attemptsMade >= maxAttempts) return null
        val millis = firstDelay.toMillis() * multiplier.pow(attemptsMade - 1)
        return Duration.ofMillis(min(millis, maxDelay.toMillis().toDouble()).toLong())
    }
}

/** A retried piece of work has used its last attempt: ERROR log plus app_retry_exhausted_total{kind}. */
@Component
class RetryAlerts(private val meters: MeterRegistry) {
    private val log = LoggerFactory.getLogger(RetryAlerts::class.java)

    fun exhausted(kind: String, id: Any, attempts: Int, cause: Throwable) {
        meters.counter("app.retry.exhausted", "kind", kind).increment()
        log.error("{} {} failed for good after {} attempts", kind, id, attempts, cause)
    }
}
```

## Example: the welcome email

`AccountService.create` ([§6](06-domain-module.md)) writes a `welcome_emails` row in the same transaction as the account, so the email is queued exactly when the account exists. Its primary key is the account id, so writing it twice changes nothing. When another module owns the reaction, its `@ApplicationModuleListener` writes the row instead ([§7](07-events.md)).

**`V202608280011__account.sql`** — the module's table and its retry table

```sql
CREATE TABLE accounts (
    id           uuid PRIMARY KEY,
    email        text NOT NULL UNIQUE,
    display_name text NOT NULL,
    status       text NOT NULL CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    created_by   text NOT NULL,             -- the AppPrincipal subject that created it
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    version      bigint NOT NULL DEFAULT 0
);
CREATE INDEX accounts_keyset ON accounts (created_at, id);

CREATE TABLE welcome_emails (
    account_id      uuid PRIMARY KEY REFERENCES accounts (id),
    email           text NOT NULL,
    status          text NOT NULL CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    attempts        int NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL,
    last_error      text,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL
);
CREATE INDEX welcome_emails_due ON welcome_emails (next_attempt_at) WHERE status = 'PENDING';
```

**`account/internal/WelcomeEmailRepository.kt`**

```kotlin
package {{pkg}}.account.internal

import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import {{pkg}}.platform.generated.jooq.tables.references.WELCOME_EMAILS

enum class WelcomeEmailStatus { PENDING, SENT, FAILED }

data class WelcomeEmail(val accountId: UUID, val email: String, val attempts: Int)

@Repository
class WelcomeEmailRepository(private val dsl: DSLContext) {

    fun queue(accountId: UUID, email: String, now: Instant) {
        dsl.insertInto(WELCOME_EMAILS)
            .set(WELCOME_EMAILS.ACCOUNT_ID, accountId).set(WELCOME_EMAILS.EMAIL, email)
            .set(WELCOME_EMAILS.STATUS, WelcomeEmailStatus.PENDING.name).set(WELCOME_EMAILS.NEXT_ATTEMPT_AT, now.toDb())
            .set(WELCOME_EMAILS.CREATED_AT, now.toDb()).set(WELCOME_EMAILS.UPDATED_AT, now.toDb())
            .onConflictDoNothing()
            .execute()
    }

    fun due(now: Instant, limit: Int): List<WelcomeEmail> =
        dsl.selectFrom(WELCOME_EMAILS)
            .where(WELCOME_EMAILS.STATUS.eq(WelcomeEmailStatus.PENDING.name)).and(WELCOME_EMAILS.NEXT_ATTEMPT_AT.le(now.toDb()))
            .orderBy(WELCOME_EMAILS.NEXT_ATTEMPT_AT).limit(limit)
            .fetch { WelcomeEmail(it.accountId, it.email, checkNotNull(it.attempts)) }   // DEFAULT 0: nullable in the record

    /** Records one attempt. Guarded by the attempt count read before it, so a stale writer changes nothing. */
    fun recordAttempt(email: WelcomeEmail, status: WelcomeEmailStatus, nextAttemptAt: Instant?, error: String?, now: Instant) {
        var update = dsl.update(WELCOME_EMAILS)
            .set(WELCOME_EMAILS.STATUS, status.name).set(WELCOME_EMAILS.ATTEMPTS, email.attempts + 1)
            .set(WELCOME_EMAILS.LAST_ERROR, error).set(WELCOME_EMAILS.UPDATED_AT, now.toDb())
        if (nextAttemptAt != null) update = update.set(WELCOME_EMAILS.NEXT_ATTEMPT_AT, nextAttemptAt.toDb())
        update.where(WELCOME_EMAILS.ACCOUNT_ID.eq(email.accountId)).and(WELCOME_EMAILS.ATTEMPTS.eq(email.attempts)).execute()
    }

    private fun Instant.toDb(): OffsetDateTime = atOffset(ZoneOffset.UTC)
}
```

**`account/internal/SendWelcomeEmailsJob.kt`**

```kotlin
package {{pkg}}.account.internal

import java.time.Clock
import java.time.Duration
import {{pkg}}.platform.jobs.JobContext
import {{pkg}}.platform.jobs.JobSchedule
import {{pkg}}.platform.jobs.RetryAlerts
import {{pkg}}.platform.jobs.RetryPolicy
import {{pkg}}.platform.jobs.ScheduledJob
import {{pkg}}.platform.mail.MailDeliveryException
import {{pkg}}.platform.mail.Mailer

class SendWelcomeEmailsJob(
    private val emails: WelcomeEmailRepository,
    private val mailer: Mailer,
    private val alerts: RetryAlerts,
    private val clock: Clock,
) : ScheduledJob {
    override val name = "account.send-welcome-emails"
    override val schedule = JobSchedule.FixedDelay(Duration.ofSeconds(30))
    override val timeout: Duration = Duration.ofMinutes(2)

    override fun run(context: JobContext) {
        for (email in emails.due(clock.instant(), BATCH)) {
            context.checkDeadline()
            send(email)
        }
    }

    private fun send(email: WelcomeEmail) {
        val attemptsMade = email.attempts + 1
        try {
            // the provider deduplicates on the key: a crash between sending and recording never sends twice
            mailer.send(to = email.email, template = "welcome", idempotencyKey = "welcome-${email.accountId}")
            emails.recordAttempt(email, WelcomeEmailStatus.SENT, null, null, clock.instant())
        } catch (e: MailDeliveryException) {   // retryable; anything else fails this run and the row is retried next run
            val delay = RETRY.delayAfter(attemptsMade)
            if (delay == null) {
                emails.recordAttempt(email, WelcomeEmailStatus.FAILED, null, e.message, clock.instant())
                alerts.exhausted(name, email.accountId, attemptsMade, e)
            } else {
                emails.recordAttempt(email, WelcomeEmailStatus.PENDING, clock.instant().plus(delay), e.message, clock.instant())
            }
        }
    }

    companion object {
        const val BATCH = 100
        val RETRY = RetryPolicy(maxAttempts = 6, firstDelay = Duration.ofSeconds(30), multiplier = 4.0, maxDelay = Duration.ofHours(6))
    }
}
```

**`account/internal/AccountJobsConfiguration.kt`**

```kotlin
package {{pkg}}.account.internal

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock
import {{pkg}}.platform.jobs.RetryAlerts
import {{pkg}}.platform.jobs.ScheduledJob
import {{pkg}}.platform.mail.Mailer

@Configuration
class AccountJobsConfiguration {
    @Bean fun sendWelcomeEmails(emails: WelcomeEmailRepository, mailer: Mailer, alerts: RetryAlerts, clock: Clock): ScheduledJob =
        SendWelcomeEmailsJob(emails, mailer, alerts, clock)
}
```

**`platform/mail/Mailer.kt`** — the port; its implementation is an adapter for the chosen provider

```kotlin
package {{pkg}}.platform.mail

/** Sends one templated email. Every call has a timeout; the provider deduplicates on [idempotencyKey]. */
interface Mailer {
    /** @throws MailDeliveryException when the provider refuses the message or cannot be reached. */
    fun send(to: String, template: String, idempotencyKey: String)
}

class MailDeliveryException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
```

**`platform/mail/LoggingMailer.kt`** — local and test profiles only; a deployed environment declares the provider's adapter

```kotlin
package {{pkg}}.platform.mail

import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

/** Stand-in for the provider adapter where no provider is configured: logs instead of sending. */
@Component
@Profile("local", "test")
class LoggingMailer : Mailer {
    private val log = LoggerFactory.getLogger(LoggingMailer::class.java)

    override fun send(to: String, template: String, idempotencyKey: String) {
        log.info("not sending {} mail {}: no mail provider in this profile", template, idempotencyKey)
    }
}
```

Without a `Mailer` bean the context does not start, so every deployed profile needs the provider's adapter (with a timeout on its HTTP client) as a `@Component` of its own.

**`billing/internal/NightlyInvoiceJob.kt`** — a calendar job, same class-plus-config rule

```kotlin
package {{pkg}}.billing.internal

import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import {{pkg}}.platform.jobs.JobContext
import {{pkg}}.platform.jobs.JobSchedule
import {{pkg}}.platform.jobs.ScheduledJob

class NightlyInvoiceJob(private val invoices: InvoiceService, private val clock: Clock) : ScheduledJob {
    override val name = "billing.nightly-invoice"          // stable forever; renaming loses its job_run history
    override val schedule = JobSchedule.Cron("0 0 2 * * *") // 02:00 in platform.clock.zone
    override val timeout: Duration = Duration.ofMinutes(30)

    // issueFor(day) issues only what is not yet issued for that day, so a rerun after a timeout or crash finishes the job
    override fun run(context: JobContext) = invoices.issueFor(LocalDate.now(clock).minusDays(1), context::checkDeadline)
}

// in BillingJobsConfiguration:  @Bean fun nightlyInvoice(s: InvoiceService, c: Clock): ScheduledJob = NightlyInvoiceJob(s, c)
```

| Choice | Value to use |
|---|---|
| schedule | `FixedDelay` for draining due rows (30 s – 5 min); `Cron` for calendar work, in `platform.clock.zone` |
| timeout | at least 2× the run's p99 and well under the interval; the job calls `checkDeadline()` between batches |
| batch | bounded (≤ 100 outbound calls, ≤ 1000 rows); the next run picks up the rest |
| idempotency | select work by state, guard updates by what you read, give outbound calls an idempotency key, upsert rather than insert |
| retry policy | one `RetryPolicy` per kind of work; outbound calls: `maxAttempts` 5–8, `firstDelay` 30 s, `multiplier` 4, `maxDelay` ≤ 6 h |
| connections | each running job holds one extra pool connection for its lock; size `maximum-pool-size` for request load + concurrently running jobs |

Session-pooling proxies are fine. A transaction-pooling proxy (PgBouncer in `transaction` mode) also keeps the lock, because the runner holds a transaction open for the whole run; do not set `idle_in_transaction_session_timeout` below the longest job timeout.

## Alerts

**`Prometheus rules (in the monitoring stack, not in this repository)`**

```yaml
groups:
  - name: {{name}}-background-work
    rules:
      - alert: JobRunFailed
        expr: increase(app_job_runs_total{outcome=~"failed|timed_out"}[15m]) > 0
      - alert: JobNotSucceeding          # one rule per job: about 3x its interval
        expr: time() - app_job_last_success_seconds{job="account.send-welcome-emails"} > 300
      - alert: RetryExhausted
        expr: increase(app_retry_exhausted_total[15m]) > 0
      - alert: EventPublicationAbandoned
        expr: app_events_abandoned > 0
```

`job_run` answers "what ran, where, and how did it end" for any incident: `SELECT job_name, node_id, status, started_at, finished_at, error FROM job_run ORDER BY started_at DESC LIMIT 50`. It grows by one row per run, about 2,900 a day for a 30-second job: prune it with a `Cron` job of the same shape that deletes finished rows older than 90 days in batches.

## Next steps

- [09. Tests](09-tests.md): the integration test base, the architecture and coverage tests, and the shape of every endpoint and job test.
- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [Get the time from the Clock](../guides/clock.md): why every job reads time from the injected `Clock`.
