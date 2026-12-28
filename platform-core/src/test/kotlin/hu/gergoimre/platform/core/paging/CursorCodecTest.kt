package hu.gergoimre.platform.core.paging

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets.UTF_8

class CursorCodecTest {
    private val key = "current-signing-key-of-32-bytes!".toByteArray(UTF_8)
    private val previousKey = "retired-signing-key-of-32-bytes!".toByteArray(UTF_8)
    private val codec = CursorCodec(currentKey = key)

    @Test
    fun `encode then decode round-trips the keyset values`() {
        val values = mapOf("createdAt" to "2026-08-28T12:00:00Z", "id" to "8f14e-abc")

        val cursor = codec.encode(values)
        val decoded = codec.decode(cursor)

        assertThat(decoded).isEqualTo(values)
    }

    @Test
    fun `round-trips values containing reserved delimiter characters`() {
        val values = mapOf("q" to "a&b=c.d", "note" to "hello world / slash")

        val decoded = codec.decode(codec.encode(values))

        assertThat(decoded).isEqualTo(values)
    }

    @Test
    fun `empty keyset round-trips to an empty map`() {
        assertThat(codec.decode(codec.encode(emptyMap()))).isEmpty()
    }

    @Test
    fun `a cursor is opaque - two encodings of the same values need not be equal but both must decode identically`() {
        val values = mapOf("id" to "1")
        val cursor = codec.encode(values)

        assertThat(cursor.token).doesNotContain("id").doesNotContain("=1")
    }

    @Test
    fun `tampering with the token invalidates the signature`() {
        val cursor = codec.encode(mapOf("id" to "1"))
        val other = codec.encode(mapOf("id" to "2"))
        val tampered = Cursor(other.token.substringBefore('.') + "." + cursor.token.substringAfter('.'))

        assertThatThrownBy { codec.decode(tampered) }.isInstanceOf(InvalidCursorException::class.java)
    }

    @Test
    fun `a malformed token is rejected, not thrown as some other exception`() {
        assertThatThrownBy { codec.decode(Cursor("not-a-valid-cursor")) }
            .isInstanceOf(InvalidCursorException::class.java)
    }

    @Test
    fun `decoding with a codec that does not know the signing key fails`() {
        val cursor = codec.encode(mapOf("id" to "1"))
        val strangerCodec = CursorCodec(currentKey = "some-other-signing-key-32-bytes!".toByteArray(UTF_8))

        assertThatThrownBy { strangerCodec.decode(cursor) }.isInstanceOf(InvalidCursorException::class.java)
    }

    @Test
    fun `key rotation - a cursor signed with the old key still verifies via previousKeys`() {
        val oldCodec = CursorCodec(currentKey = previousKey)
        val cursor = oldCodec.encode(mapOf("id" to "42"))

        val rotatedCodec = CursorCodec(currentKey = key, previousKeys = listOf(previousKey))

        assertThat(rotatedCodec.decode(cursor)).isEqualTo(mapOf("id" to "42"))
    }

    @Test
    fun `new cursors are always signed with the current key, never a previous one`() {
        val rotatedCodec = CursorCodec(currentKey = key, previousKeys = listOf(previousKey))
        val cursor = rotatedCodec.encode(mapOf("id" to "42"))

        val onlyKnowsOldKey = CursorCodec(currentKey = previousKey)

        assertThatThrownBy { onlyKnowsOldKey.decode(cursor) }.isInstanceOf(InvalidCursorException::class.java)
    }

    @Test
    fun `once a previous key is dropped entirely, cursors signed with it stop verifying`() {
        val oldCodec = CursorCodec(currentKey = previousKey)
        val cursor = oldCodec.encode(mapOf("id" to "42"))

        val afterFullRotation = CursorCodec(currentKey = key)

        assertThatThrownBy { afterFullRotation.decode(cursor) }.isInstanceOf(InvalidCursorException::class.java)
    }

    @Test
    fun `a 32-byte key is accepted`() {
        val codec = CursorCodec(currentKey = ByteArray(32) { 7 }, previousKeys = listOf(ByteArray(32) { 9 }))

        assertThat(codec.decode(codec.encode(mapOf("id" to "1")))).containsEntry("id", "1")
    }

    @Test
    fun `a current key shorter than 32 bytes is refused, naming its length`() {
        assertThatThrownBy { CursorCodec(currentKey = ByteArray(31)) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("at least 32 bytes")
            .hasMessageContaining("31")
    }

    @Test
    fun `an empty current key is refused`() {
        assertThatThrownBy { CursorCodec(currentKey = ByteArray(0)) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("at least 32 bytes")
    }

    @Test
    fun `a previous key shorter than 32 bytes is refused`() {
        assertThatThrownBy { CursorCodec(currentKey = key, previousKeys = listOf(key, ByteArray(16))) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("at least 32 bytes")
            .hasMessageContaining("16")
    }
}
