package hu.gergoimre.platform.core.paging

import hu.gergoimre.platform.core.error.ErrorType
import hu.gergoimre.platform.core.error.PlatformException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val ALGORITHM = "HmacSHA256"
private const val HTTP_BAD_REQUEST = 400
private const val MIN_KEY_BYTES = 32
private val ENCODER: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
private val DECODER: Base64.Decoder = Base64.getUrlDecoder()

/**
 * An opaque keyset-pagination cursor. The only legal operations on a [Cursor] are
 * [CursorCodec.encode] and [CursorCodec.decode] — nothing inspects [token] directly, so
 * a future change to the wire format never touches a caller. Safe to hand to a client
 * as an opaque `nextCursor` string; it carries no information a client can read without
 * the signing key.
 */
@JvmInline
value class Cursor(
    val token: String,
)

enum class CursorError(
    override val code: String,
    override val status: Int,
) : ErrorType {
    INVALID_CURSOR("paging.invalid_cursor", HTTP_BAD_REQUEST),
}

/**
 * A [Cursor] whose signature does not verify against the current or any previous key,
 * or whose token is not well-formed. Thrown for both a tampered cursor and a garbled
 * or expired one — a client-supplied cursor is untrusted input either way. A
 * [PlatformException] so a web layer's generic exception-handling tier renders it as
 * `400` — this is caller (client) error, not a server fault.
 */
class InvalidCursorException(
    message: String,
) : PlatformException(CursorError.INVALID_CURSOR, message)

/**
 * Signs and verifies [Cursor]s with HMAC-SHA256.
 *
 * The keyset values a cursor carries are entirely caller-defined: an ordered map of
 * field name to its string-encoded last-seen value (e.g. `"createdAt"` to an ISO-8601
 * instant, `"id"` to a UUID string). [CursorCodec] never interprets them — it only
 * signs and verifies the payload as a whole, which is what keeps this class in
 * platform-core with no Spring or Jackson dependency.
 *
 * **Key rotation**: [decode] accepts a cursor signed with [currentKey] *or* any key in
 * [previousKeys], so a key can be rotated (push the new key as `currentKey`, move the
 * old one into `previousKeys`) without invalidating cursors already handed out to
 * clients. [encode] always signs with [currentKey] only — once every in-flight cursor
 * has had time to expire, drop the retired key from `previousKeys`.
 *
 * Every key must be at least 32 bytes (HMAC-SHA256's own output size), random, and
 * secret; a shorter one is an [IllegalArgumentException] here, at construction.
 *
 * A cursor carries no caller, endpoint or expiry: any client holding one can replay it,
 * on any endpoint that uses the same key, for as long as the key is known. Put what must
 * be bound into [encode]'s values and check it after [decode].
 */
class CursorCodec(
    private val currentKey: ByteArray,
    private val previousKeys: List<ByteArray> = emptyList(),
) {
    init {
        require(currentKey.size >= MIN_KEY_BYTES) {
            "CursorCodec currentKey must be at least $MIN_KEY_BYTES bytes, got ${currentKey.size}"
        }
        previousKeys.forEachIndexed { index, key ->
            require(key.size >= MIN_KEY_BYTES) {
                "CursorCodec previousKeys[$index] must be at least $MIN_KEY_BYTES bytes, got ${key.size}"
            }
        }
    }

    /** Signs [values] with [currentKey] into an opaque [Cursor]. */
    fun encode(values: Map<String, String>): Cursor {
        val payload = serialize(values)
        val signature = sign(payload, currentKey)
        return Cursor("${ENCODER.encodeToString(payload)}.${ENCODER.encodeToString(signature)}")
    }

    /**
     * Verifies [cursor] against [currentKey], falling back to each of [previousKeys] in
     * order, and returns the keyset values it carries.
     *
     * @throws InvalidCursorException if the token is malformed or its signature matches
     *   none of the known keys.
     */
    fun decode(cursor: Cursor): Map<String, String> {
        val parts = cursor.token.split(".")
        if (parts.size != 2) throw InvalidCursorException("Malformed cursor")

        val payload = decodeBase64OrThrow(parts[0])
        val signature = decodeBase64OrThrow(parts[1])

        val knownKeys = listOf(currentKey) + previousKeys
        val verified = knownKeys.any { key -> MessageDigest.isEqual(sign(payload, key), signature) }
        if (!verified) throw InvalidCursorException("Cursor signature does not match any known key")

        return deserialize(payload)
    }

    private fun decodeBase64OrThrow(part: String): ByteArray =
        try {
            DECODER.decode(part)
        } catch (e: IllegalArgumentException) {
            throw InvalidCursorException("Malformed cursor").apply { initCause(e) }
        }

    private fun sign(
        payload: ByteArray,
        key: ByteArray,
    ): ByteArray {
        val mac = Mac.getInstance(ALGORITHM)
        mac.init(SecretKeySpec(key, ALGORITHM))
        return mac.doFinal(payload)
    }

    private fun serialize(values: Map<String, String>): ByteArray =
        values.entries
            .joinToString("&") { (key, value) -> "${URLEncoder.encode(key, UTF_8)}=${URLEncoder.encode(value, UTF_8)}" }
            .toByteArray(UTF_8)

    private fun deserialize(payload: ByteArray): Map<String, String> {
        val text = String(payload, UTF_8)
        if (text.isEmpty()) return emptyMap()
        return text.split("&").associate { entry ->
            val separator = entry.indexOf('=')
            if (separator < 0) throw InvalidCursorException("Malformed cursor payload")
            val key = entry.substring(0, separator)
            val value = entry.substring(separator + 1)
            URLDecoder.decode(key, UTF_8) to URLDecoder.decode(value, UTF_8)
        }
    }
}
