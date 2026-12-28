# Publish events and make ids

Module: `platform-core` (`hu.gergoimre.platform.core.event`, `hu.gergoimre.platform.core.id`).

Every service eventually needs the same three small things: a stable shape for an event
crossing a boundary, the *same* id twice on purpose (redelivery), and a type per id at no
runtime cost.

On this page you'll implement a `DomainEvent`, derive a `deterministicId`, and bind id
value classes to JDBC with `Identifier`.

## `DomainEvent`

### How

A real, compiling implementation from
[`examples/single-tenant`](../../examples/single-tenant/src/main/kotlin/hu/gergoimre/platform/examples/singletenant/ChargeCompleted.kt)
— not wired to a publisher (this example has no broker/outbox), but a genuine
`DomainEvent`:

<!-- include: examples/single-tenant/src/main/kotlin/hu/gergoimre/platform/examples/singletenant/ChargeCompleted.kt -->
```kotlin
package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.core.event.DomainEvent
import java.time.Instant
import java.util.UUID

/**
 * A domain event this app could publish after a successful charge - see
 * docs/guides/domain-events-and-ids.md. Not actually published anywhere (this example
 * has no broker/outbox wiring); it exists to show a real, compiling `DomainEvent`
 * implementation.
 */
data class ChargeCompleted(
    override val eventId: UUID,
    override val occurredAt: Instant,
    override val version: Int = 1,
    val orderId: String,
    val amount: Int,
) : DomainEvent
```

`platform-core` defines only the contract — you always implement it yourself:

```kotlin
interface DomainEvent {
    val eventId: UUID       // stable identity, for dedup on the consuming side
    val occurredAt: Instant // from an injected Clock — never Instant.now()
    val version: Int        // schema version, incremented on a breaking payload change
}
```

### Configuration

None — no bean, no publisher, no broker integration. `DomainEvent` is a data contract
only; how you publish/consume it (Spring's `ApplicationEventPublisher`, a message
broker, an outbox table) is entirely up to you.

### Behaviour under failure

N/A — this is a plain interface with no runtime behavior of its own.

> [!IMPORTANT]
> `occurredAt` must come from an injected `java.time.Clock`, never `Instant.now()` — the
> [clock-discipline gates](clock.md) enforce this the same as any other main-source call
> site, in *your* code, since `DomainEvent` itself has no constructor to inject into.

### Testing it

Use [`MutableClock`](clock.md) to assert `occurredAt` deterministically — the real test
from
[`ChargeCompletedTest`](../../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/ChargeCompletedTest.kt):

<!-- include: examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/ChargeCompletedTest.kt#L11-L19 -->
```kotlin
    @Test
    fun `occurredAt comes from the injected clock`() {
        val clock = MutableClock().apply { fixedAt(Instant.parse("2026-01-01T00:00:00Z")) }

        val event =
            ChargeCompleted(eventId = UUID.randomUUID(), occurredAt = clock.instant(), orderId = "42", amount = 1000)

        assertThat(event.occurredAt).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"))
    }
```

## `deterministicId`

### How

```kotlin
val eventId = deterministicId(namespace = "welcome-email", id = "account-42")
// same (namespace, id) always produces the same UUID — a redelivery is a no-op for a dedup check
```

Useful for an identifier derived from an external key — a webhook's own event id, a
natural key from an upstream system — so a redelivery produces the *same* id rather than
a fresh one, letting a downstream consumer dedup on `eventId` alone.

### Behaviour under failure

N/A — pure function, no exceptions, no external calls. `deterministicId("ab", "c")` and
`deterministicId("a", "bc")` never collide despite sharing the same raw characters: the
`:` delimiter is hashed as part of the input, not just a display separator.

### Testing it

```kotlin
assertThat(deterministicId("welcome-email", "account-42"))
    .isEqualTo(deterministicId("welcome-email", "account-42"))
```

## `Identifier` (JDBC helper for id value classes)

### Why

A raw `UUID` parameter lets `transfer(fromAccount, toAccount)` compile even with the
arguments swapped. Give every id its own type instead — at zero runtime cost, since the
JVM sees a plain `UUID` wherever the value class is used as its own concrete type.

### How

```kotlin
@JvmInline
value class AccountId(override val value: UUID) : Identifier

// Writing:
statement.setIdentifier(1, accountId)

// Reading:
val accountId = resultSet.getIdentifier("account_id", ::AccountId)
```

```kotlin
interface Identifier { val value: UUID }
fun PreparedStatement.setIdentifier(parameterIndex: Int, id: Identifier)
fun <T : Identifier> ResultSet.getIdentifier(columnLabel: String, factory: (UUID) -> T): T
```

This is a marker interface plus two extension functions over plain `java.sql` types —
**not** a `RowMapper` or Spring's `SingleColumnRowMapper`; there is no Spring dependency
at this layer at all.

### Configuration

None — no bean, no wiring. Use the extension functions directly wherever you build a
`PreparedStatement`/`RowMapper`.

### Behaviour under failure

`getIdentifier` reads the column via `getObject(columnLabel, UUID::class.java)` —
a `null`/wrong-type column throws whatever `ResultSet.getObject` throws for your JDBC
driver; `Identifier` adds no extra validation on top.

### Testing it

Exercise it against a real JDBC connection (an in-memory H2/Postgres/Testcontainers
connection) rather than mocking `ResultSet`/`PreparedStatement` — the extension
functions are thin enough that a mock mostly tests the mock.

### Gotchas

- Implementing `Identifier` is optional — it only exists to make the two helper
  functions generic. Don't introduce a shared open/abstract identifier base class
  instead: a value class can't extend one, and a common supertype used as the
  identifier's actual type makes every id interchangeable again, defeating the point.
- A value class implementing an interface **boxes** wherever it's used *as* that
  interface (i.e., only inside `setIdentifier`/`getIdentifier` themselves) — domain code
  that keeps passing the concrete `AccountId` type stays unboxed.
- Jackson needs no extra code to serialize `AccountId` as its wrapped `UUID` — with
  `jackson-module-kotlin` on the classpath, a value class already serializes as its
  wrapped value. The one caveat: the wrapped type must be non-null (`val value: UUID`,
  never `UUID?`).

## Next steps

- [Get the time from the Clock](clock.md): where `occurredAt` comes from.
- [Make a POST safe to retry](idempotency.md): deduplicate retried writes at the HTTP
  edge.
- [API reference](../reference/api.md): every public type's contract.
