package hu.gergoimre.platform.core.error

/**
 * The only thing every module agrees on: an error has a stable machine code and an
 * HTTP status. No instances live here — no module's errors, no enum of everything,
 * nothing that grows when a feature is added.
 *
 * [status] is a plain HTTP status code (e.g. `404`), not `org.springframework.http.HttpStatus`:
 * platform-core has no Spring dependency at all. platform-web's renderer converts it
 * with `HttpStatus.valueOf(errorType.status)`.
 */
interface ErrorType {
    /** A stable machine code, e.g. `"iam.account.not_found"` — stable forever once shipped. */
    val code: String

    /** The HTTP status this error renders as, e.g. `404`. */
    val status: Int

    /**
     * The human sentence rendered as the wire `detail` when a throw site doesn't supply
     * its own. Defaults to a title-cased rendering of [code]'s last dot-segment
     * (`"account.not_found"` -> `"Not found"`); override for a better sentence.
     */
    val message: String
        get() =
            code
                .substringAfterLast('.')
                .replace('_', ' ')
                .replaceFirstChar { it.uppercase() }
}

/**
 * The base type every domain error extends. [errorType] and [message] carry the wire
 * shape; [properties] is the wire payload.
 *
 * **The properties rule**: [properties] goes to the wire verbatim, so it may only
 * carry identifiers and user-supplied values the caller already knows — never
 * internal state, never another user's data. Before adding a property, ask: would I
 * be happy to see this map in a screenshot on a public forum?
 *
 * Declare a subclass only when it pins a payload shape a hand-built map at multiple
 * throw sites could get wrong (see the module docs for the worked example). An error
 * that carries nothing needs no subclass — throw `PlatformException(SomeError.CODE)` directly.
 */
open class PlatformException(
    val errorType: ErrorType,
    override val message: String = errorType.message,
    val properties: Map<String, Any?> = emptyMap(),
    cause: Throwable? = null,
) : RuntimeException(message, cause)
