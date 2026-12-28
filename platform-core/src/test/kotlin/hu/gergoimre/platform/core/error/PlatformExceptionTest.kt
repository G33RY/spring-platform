package hu.gergoimre.platform.core.error

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

private enum class TestError(
    override val code: String,
    override val status: Int,
) : ErrorType {
    NOT_FOUND("test.thing.not_found", 404),
    ACCOUNT_NOT_FOUND("account.not_found", 404),
    PAYMENT_DECLINED("billing.payment_declined", 402),
}

private enum class OverridingTestError(
    override val code: String,
    override val status: Int,
    override val message: String,
) : ErrorType {
    RATE_LIMITED("api.rate_limited", 429, "Too many requests — try again shortly"),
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

    @Test
    fun `an ErrorType derives its default message from the last dot-segment of its code`() {
        assertThat(TestError.ACCOUNT_NOT_FOUND.message).isEqualTo("Not found")
        assertThat(TestError.PAYMENT_DECLINED.message).isEqualTo("Payment declined")
    }

    @Test
    fun `an ErrorType may override the derived message with its own sentence`() {
        assertThat(OverridingTestError.RATE_LIMITED.message).isEqualTo("Too many requests — try again shortly")
    }

    @Test
    fun `PlatformException defaults its message to the error type's message when none is given`() {
        val exception = PlatformException(TestError.ACCOUNT_NOT_FOUND)

        assertThat(exception.message).isEqualTo("Not found")
    }
}
