package hu.gergoimre.platform.examples.invoicing

import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class PagingConfigurationTest {
    @Test
    fun `refuses to start without a cursor key, saying which setting is missing`() {
        assertThatThrownBy { PagingConfiguration().cursorCodec(InvoicingProperties(cursorKey = "")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("invoicing.cursor-key is not set")
            .hasMessageContaining("INVOICING_CURSOR_KEY")
    }
}
