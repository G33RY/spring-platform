package com.g33ry.platform.core.error

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

private enum class TestError(
    override val code: String,
    override val status: Int,
) : ErrorType {
    NOT_FOUND("test.thing.not_found", 404),
}

class PlatformExceptionTest {
    @Test
    fun `carries the error type, message, properties and cause verbatim`() {
        val cause = RuntimeException("root cause")
        val exception =
            PlatformException(
                errorType = TestError.NOT_FOUND,
                message = "Thing not found",
                properties = mapOf("thingId" to "42"),
                cause = cause,
            )

        assertThat(exception.errorType).isEqualTo(TestError.NOT_FOUND)
        assertThat(exception.message).isEqualTo("Thing not found")
        assertThat(exception.properties).isEqualTo(mapOf("thingId" to "42"))
        assertThat(exception.cause).isSameAs(cause)
    }

    @Test
    fun `properties default to empty when the error carries no payload`() {
        val exception = PlatformException(TestError.NOT_FOUND, "Thing not found")

        assertThat(exception.properties).isEmpty()
    }
}
