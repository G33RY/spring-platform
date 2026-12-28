package hu.gergoimre.platform.core.id

import java.nio.charset.StandardCharsets.UTF_8
import java.util.UUID

/**
 * A stable id derived from [namespace] and [id] — the same inputs always yield the same
 * UUID. Useful for an identifier derived from an external key (a webhook's own event
 * id, a natural key from an upstream system) so a redelivery produces the same id
 * rather than a fresh one.
 */
fun deterministicId(
    namespace: String,
    id: String,
): UUID = UUID.nameUUIDFromBytes("$namespace:$id".toByteArray(UTF_8))
