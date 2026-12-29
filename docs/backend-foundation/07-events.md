# 07. Events

**Step 7 of 14.** This page sets up how modules talk to each other: synchronous calls, domain events, recovery and retention.

Modules communicate two ways. **Synchronous calls** through the other module's `api/` interface when the caller needs an answer or must fail if the other module fails. **Domain events** when a module announces a fact and must not care who reacts. Both are enforced by Modulith; nothing else crosses a module boundary.

## Synchronous calls

- Use for queries (`AccountApi.find(id)`) and for commands that are part of the caller's own operation and must roll back with it (`BillingApi.reserveCredit(...)` inside an order creation).
- The interface and its DTOs live in `<module>/api/`; the implementation is the module's own `@Service` ([§6](06-domain-module.md): `AccountService : AccountApi`). The caller injects the interface and declares `"account :: api"` in its `ModuleMetadata`.
- Errors cross the boundary as the callee's `PlatformException`s; the caller does not translate them.
- Same transaction: a call from a `@Transactional` service joins it. A cycle between two modules' `api`s is rejected by `ModularityTest` — resolve it by moving the shared piece into the lower module or replacing one direction with an event.

**`billing/internal/InvoiceService.kt`** — synchronous cross-module call

```kotlin
@Service
class InvoiceService(private val accounts: AccountApi, private val repository: InvoiceRepository, private val clock: Clock) {
    @Transactional
    fun issue(accountId: UUID, lines: List<InvoiceLine>): Invoice {
        val account = accounts.find(accountId) ?: throw AccountNotFound(accountId)   // callee's error type, unchanged
        return repository.insert(Invoice.new(Ids.newId(clock), account.id, account.email, lines, clock.instant()))
    }
}
```

## Domain events

Persisted by Spring Modulith's JDBC event publication registry: a publication is written in the publishing transaction (`PUBLISHED`), handed to the listener asynchronously after commit (`PROCESSING`), and archived as `COMPLETED` when the listener returns.

A listener that throws leaves it `FAILED`; a publication stuck before or during processing is marked `FAILED` by the staleness monitor; failed ones are resubmitted by a job until the attempt budget runs out, then `ABANDONED` with an alert (below). No message broker is part of the base.

## Schema

Add one migration, `V202608280007__event_publication.sql`, containing `org/springframework/modulith/events/jdbc/schemas/v2/schema-postgresql.sql` and `.../schemas/v2/schema-postgresql-archive.sql` from the `spring-modulith-events-jdbc` jar of the pinned version, concatenated (publication table plus the archive table used by `completion-mode: archive`). The `v1` files next to them are the legacy layout without the 2.x `status`, `completion_attempts` and `last_resubmission_date` columns; a new project never uses them. Do not enable `spring.modulith.events.jdbc.schema-initialization`; Flyway owns DDL.

## Contract

- An event is an immutable `data class` in `<module>/events/` implementing `platform-core`'s `DomainEvent` (`eventId`, `occurredAt`, `version`). Name it in the past tense: `AccountCreated`, `InvoiceIssued`.
- Payload carries ids and the facts that changed, never entities or jOOQ records. Adding a field is a new `version` with a default so archived publications still deserialize; removing or renaming a field is a new event class.
- The registry stores the payload as JSON written by Boot's `JsonMapper`, so a `Money` in it follows platform-web's `MoneyJacksonModule`. Carry amounts as `amount: String` + `currency: CurrencyCode` so a stored event can't change shape with that module.
- Published only from a `@Transactional` service method through `ApplicationEventPublisher`, after the state change it describes is written.
- Consumed only with `@ApplicationModuleListener` (= `@Async @Transactional(REQUIRES_NEW) @TransactionalEventListener`). Listeners are idempotent: the same publication is delivered again after a failure, a crash or a resubmission.
- A listener only updates its own module's state, which includes writing a pending row that a job works through ([§8](08-background-work.md)). Outbound calls, retries and long work never run inside a listener.
- The publishing module never depends on who listens; a module reacting to another module's event depends on `<module> :: events` in its `ModuleMetadata`.

**`billing/ModuleMetadata.kt`** — depending on another module's api and events

```kotlin
package {{pkg}}.billing

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

@PackageInfo
@ApplicationModule(displayName = "Billing", allowedDependencies = ["platform", "account :: api", "account :: events"])
class ModuleMetadata
```

**`billing/internal/ProvisionCustomerOnAccountCreated.kt`** — cross-module reaction; name listeners by what they do, two modules listening to the same event with the same class name collide as bean names

```kotlin
package {{pkg}}.billing.internal

import org.springframework.modulith.events.ApplicationModuleListener
import org.springframework.stereotype.Component
import {{pkg}}.account.events.AccountCreated

@Component
class ProvisionCustomerOnAccountCreated(private val customers: CustomerService) {
    @ApplicationModuleListener
    fun on(event: AccountCreated) = customers.ensureCustomerFor(event.accountId)   // idempotent: insert ... on conflict do nothing
}
```

## Recovery: staleness, resubmission, abandonment

A publication is retried by state, never lost and never retried forever:

| State | Who moves it on |
|---|---|
| `PUBLISHED` | the async listener picks it up after commit; still `PUBLISHED` after `staleness.published` (the node died before dispatch) → `FAILED` |
| `PROCESSING` | the listener returns → `COMPLETED` (archived) or throws → `FAILED`; still `PROCESSING` after `staleness.processing` (the node died mid-listener) → `FAILED` |
| `FAILED` | `ResubmitFailedPublicationsJob` below resubmits it every 5 minutes → `RESUBMITTED` → `PROCESSING` |
| `ABANDONED` | terminal: it failed `resubmission.abandon-after-attempts` times ([§3](03-configuration.md)). Counted by the job below; `app_events_abandoned > 0` pages someone |

> [!WARNING]
> `republish-outstanding-events-on-restart` stays `false`: on restart it republishes everything incomplete, including publications another instance is still processing.

The staleness monitor (Modulith's own scheduled task, active because [§3](03-configuration.md) sets non-zero limits) and the job below cover the crash cases instead, from any instance.

**`platform/events/ResubmitFailedPublicationsJob.kt`**

```kotlin
package {{pkg}}.platform.events

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.modulith.events.AbandonedEventPublications
import org.springframework.modulith.events.FailedEventPublications
import org.springframework.modulith.events.ResubmissionOptions
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import {{pkg}}.platform.jobs.JobContext
import {{pkg}}.platform.jobs.JobSchedule
import {{pkg}}.platform.jobs.ScheduledJob

/** Retries failed publications; their attempt budget is spring.modulith.events.resubmission.abandon-after-attempts. */
class ResubmitFailedPublicationsJob(
    private val failed: FailedEventPublications,
    private val abandoned: AbandonedEventPublications,
    meters: MeterRegistry,
) : ScheduledJob {
    private val abandonedCount = AtomicInteger()

    init {
        Gauge.builder("app.events.abandoned", abandonedCount) { it.get().toDouble() }.register(meters)
    }

    override val name = "platform.resubmit-failed-publications"
    override val schedule = JobSchedule.FixedDelay(Duration.ofMinutes(5))
    override val timeout: Duration = Duration.ofMinutes(2)

    override fun run(context: JobContext) {
        failed.resubmit(ResubmissionOptions.defaults().withBatchSize(BATCH).withMinAge(Duration.ofMinutes(1)))
        abandonedCount.set(abandoned.findAll().size)
    }

    private companion object { const val BATCH = 100 }
}
```

An abandoned publication stays in `event_publication_archive` with status `ABANDONED` until someone acts: fix the cause, publish the event again by hand (its JSON is in `serialized_event`), then remove the entry with `AbandonedEventPublications.deletePublications { it.identifier == id }`. The cold-storage job below moves only `COMPLETED` rows, so nothing abandoned leaves the archive unseen.

## Retention: nothing is deleted

Completed publications go to Modulith's `event_publication_archive` (`completion-mode: archive`). They are never deleted; a daily job moves `COMPLETED` rows older than 30 days into a project-owned cold table that a later exporter (S3 or similar) drains. Migration `V202608280008__event_publication_cold.sql`:

**`V202608280008__event_publication_cold.sql`**

```sql
CREATE TABLE event_publication_cold (
    id                  uuid PRIMARY KEY,
    listener_id         text NOT NULL,
    event_type          text NOT NULL,
    serialized_event    text NOT NULL,
    publication_date    timestamptz NOT NULL,
    completion_date     timestamptz NOT NULL,
    completion_attempts int,
    moved_at            timestamptz NOT NULL,
    exported_at         timestamptz            -- set by the future exporter; NULL = still to ship
);
CREATE INDEX event_publication_cold_unexported ON event_publication_cold (moved_at) WHERE exported_at IS NULL;
```

**`platform/events/PublicationArchiveRepository.kt`**

```kotlin
package {{pkg}}.platform.events

import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import {{pkg}}.platform.generated.jooq.tables.references.EVENT_PUBLICATION_ARCHIVE
import {{pkg}}.platform.generated.jooq.tables.references.EVENT_PUBLICATION_COLD

@Repository
class PublicationArchiveRepository(private val dsl: DSLContext) {

    /** Moves up to [batch] COMPLETED publications finished before [cutoff] into the cold table; returns how many moved. */
    fun moveCompletedToCold(cutoff: Instant, now: Instant, batch: Int): Int = dsl.transactionResult { tx ->
        val ctx = tx.dsl()
        val archive = EVENT_PUBLICATION_ARCHIVE
        val cold = EVENT_PUBLICATION_COLD
        val ids = ctx.select(archive.ID).from(archive)
            .where(archive.STATUS.eq("COMPLETED")).and(archive.COMPLETION_DATE.lt(cutoff.toDb()))
            .orderBy(archive.COMPLETION_DATE).limit(batch).forUpdate().skipLocked()
            .fetch(archive.ID).filterNotNull()
        if (ids.isNotEmpty()) {
            ctx.insertInto(cold, cold.ID, cold.LISTENER_ID, cold.EVENT_TYPE, cold.SERIALIZED_EVENT,
                    cold.PUBLICATION_DATE, cold.COMPLETION_DATE, cold.COMPLETION_ATTEMPTS, cold.MOVED_AT)
                .select(ctx.select(archive.ID, archive.LISTENER_ID, archive.EVENT_TYPE, archive.SERIALIZED_EVENT,
                        archive.PUBLICATION_DATE, archive.COMPLETION_DATE, archive.COMPLETION_ATTEMPTS, DSL.inline(now.toDb()))
                    .from(archive).where(archive.ID.`in`(ids)))
                .onConflictDoNothing().execute()
            ctx.deleteFrom(archive).where(archive.ID.`in`(ids)).execute()
        }
        ids.size
    }

    private fun Instant.toDb(): OffsetDateTime = atOffset(ZoneOffset.UTC)
}
```

**`platform/events/ColdStoreArchivedPublicationsJob.kt`**

```kotlin
package {{pkg}}.platform.events

import java.time.Clock
import java.time.Duration
import {{pkg}}.platform.jobs.JobContext
import {{pkg}}.platform.jobs.JobSchedule
import {{pkg}}.platform.jobs.ScheduledJob

class ColdStoreArchivedPublicationsJob(private val archive: PublicationArchiveRepository, private val clock: Clock) : ScheduledJob {
    override val name = "platform.cold-store-archived-publications"
    override val schedule = JobSchedule.Cron("0 0 3 * * *")   // 03:00 in platform.clock.zone
    override val timeout: Duration = Duration.ofMinutes(10)

    override fun run(context: JobContext) {
        val cutoff = clock.instant().minus(Duration.ofDays(RETAIN_DAYS))
        do {
            context.checkDeadline()
            val moved = archive.moveCompletedToCold(cutoff, clock.instant(), BATCH)
        } while (moved == BATCH)
    }

    private companion object {
        const val RETAIN_DAYS = 30L
        const val BATCH = 1000
    }
}
```

**`platform/events/EventsJobsConfiguration.kt`**

```kotlin
package {{pkg}}.platform.events

import io.micrometer.core.instrument.MeterRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.modulith.events.AbandonedEventPublications
import org.springframework.modulith.events.FailedEventPublications
import java.time.Clock
import {{pkg}}.platform.jobs.ScheduledJob

@Configuration
class EventsJobsConfiguration {
    @Bean
    fun resubmitFailedPublications(
        failed: FailedEventPublications,
        abandoned: AbandonedEventPublications,
        meters: MeterRegistry,
    ): ScheduledJob = ResubmitFailedPublicationsJob(failed, abandoned, meters)

    @Bean fun coldStoreArchivedPublications(archive: PublicationArchiveRepository, clock: Clock): ScheduledJob =
        ColdStoreArchivedPublicationsJob(archive, clock)
}
```

Each batch's insert and delete run in one transaction, so a row is in exactly one of the two tables at all times. The exporter, when built, is another job: read `exported_at IS NULL` in batches, write to object storage, set `exported_at`; only then may a separate retention decision delete cold rows.

## Testing

**`test/.../billing/BillingEventsTest.kt`**

```kotlin
@ApplicationModuleTest(extraIncludes = ["account"])
class BillingEventsTest : IntegrationTest() {
    @Autowired lateinit var customers: CustomerService

    @Test
    fun `account creation provisions a customer`(scenario: org.springframework.modulith.test.Scenario) {
        val id = UUID.randomUUID()
        scenario.publish(AccountCreated(UUID.randomUUID(), clock.instant(), accountId = id, email = "e@x.io"))
            .andWaitForStateChange { customers.findByAccount(id) != null }   // waits until the supplier returns true
            .andVerify { it shouldBe true }
    }
}
```

Module tests use `@ApplicationModuleTest` so only the module under test and its declared dependencies boot; a publishing module's test asserts the event with `scenario.stimulate { service.create(...) }.andWaitForEventOfType(AccountCreated::class.java).toArriveAndVerify { ... }`. The `ModularityTest` ([§9](09-tests.md)) fails when a listener reaches into another module's `internal`.

## Externalizing later

If a broker is introduced, annotate the event with `@Externalized("<topic>::#{#this.accountId}")` and add the matching `spring-modulith-events-<kafka|amqp|sqs>` starter; nothing else in the module changes. Not part of the base.

## Next steps

- [08. Background work](08-background-work.md): scheduled jobs, retrying work from the database, and alerts.
- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [Publish events and make ids](../guides/domain-events-and-ids.md): the `DomainEvent` contract.
