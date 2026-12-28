package hu.gergoimre.platform.core.id

import java.sql.PreparedStatement
import java.sql.ResultSet
import java.util.UUID

/**
 * Give every identifier its own type: `@JvmInline value class AccountId(val value: UUID)`.
 * It costs nothing at runtime (the JVM sees a plain `UUID`) and makes
 * `transfer(fromAccount, toAccount)` impossible to call with the arguments swapped — a
 * class of bug unit tests routinely miss because both arguments are the same primitive
 * type.
 *
 * **Guidance, not a requirement**: implementing [Identifier] is optional and exists
 * solely so the two helpers below — [PreparedStatement.setIdentifier] and
 * [ResultSet.getIdentifier] — work for any id type without each one writing its own
 * JDBC glue. Never introduce a shared open/abstract *base class* for identifiers
 * instead of this pattern: a value class cannot extend one, and a common supertype
 * used as the identifier's actual type would make every id interchangeable again,
 * defeating the reason value classes exist. A value class implementing an interface is
 * boxed wherever it is used *as* that interface (here, only inside the two helpers
 * below) — domain code that keeps passing the concrete `AccountId` type stays
 * unboxed.
 *
 * **Jackson needs no code at all**: with `jackson-module-kotlin` on the classpath, a
 * value class already serialises as its wrapped value — implementing [Identifier]
 * changes nothing about that. The one documented caveat is that the wrapped type must
 * be non-null (`val value: UUID`, never `UUID?`), so keep identifier wrappers non-null.
 */
interface Identifier {
    val value: UUID
}

/** Binds an [Identifier]'s wrapped [UUID] as a JDBC parameter. */
fun PreparedStatement.setIdentifier(
    parameterIndex: Int,
    id: Identifier,
) {
    setObject(parameterIndex, id.value)
}

/**
 * Reads a UUID column into any [Identifier] value class via its constructor reference,
 * e.g. `rs.getIdentifier("account_id", ::AccountId)`.
 */
fun <T : Identifier> ResultSet.getIdentifier(
    columnLabel: String,
    factory: (UUID) -> T,
): T = factory(getObject(columnLabel, UUID::class.java))
