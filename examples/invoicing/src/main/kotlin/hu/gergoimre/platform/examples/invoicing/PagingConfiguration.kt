package hu.gergoimre.platform.examples.invoicing

import hu.gergoimre.platform.core.paging.CursorCodec
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.Base64

private const val MIN_KEY_BYTES = 32

/**
 * @property cursorKey base64 HMAC key that signs pagination cursors, at least 32 bytes.
 * @property previousCursorKeys keys retired by a rotation; cursors they signed stay valid.
 */
@ConfigurationProperties("invoicing")
data class InvoicingProperties(
    val cursorKey: String,
    val previousCursorKeys: List<String> = emptyList(),
)

@Configuration
class PagingConfiguration {
    @Bean
    fun cursorCodec(properties: InvoicingProperties): CursorCodec {
        check(properties.cursorKey.isNotBlank()) {
            "invoicing.cursor-key is not set: set INVOICING_CURSOR_KEY to 32+ random bytes, base64"
        }
        return CursorCodec(
            currentKey = decodeKey("invoicing.cursor-key", properties.cursorKey),
            previousKeys = properties.previousCursorKeys.map { decodeKey("invoicing.previous-cursor-keys", it) },
        )
    }

    private fun decodeKey(
        property: String,
        base64: String,
    ): ByteArray {
        val key =
            try {
                Base64.getDecoder().decode(base64)
            } catch (e: IllegalArgumentException) {
                throw IllegalStateException("$property is not valid base64", e)
            }
        check(key.size >= MIN_KEY_BYTES) { "$property must decode to at least $MIN_KEY_BYTES bytes, got ${key.size}" }
        return key
    }
}
