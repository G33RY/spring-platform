package hu.gergoimre.platform.security.edge

import hu.gergoimre.platform.observability.test.MutableClock
import hu.gergoimre.platform.security.PlatformSecurityProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.jwt.JwtValidationException
import java.time.Duration
import java.time.Instant

/**
 * Token expiry is judged by the injected Clock, the same one [LocalTokenMinter] stamps
 * tokens with - so an app test that freezes time with MutableClock can still call its
 * own endpoints with minted tokens.
 */
class LocalEdgeClockTest {
    private val clock = MutableClock().apply { fixedAt(Instant.parse("2020-01-01T12:00:00Z")) }
    private val edge =
        LocalEdgeConfiguration(clock, PlatformSecurityProperties(edge = PlatformSecurityProperties.EDGE_LOCAL))
    private val decoder = edge.jwtDecoder()
    private val minter = edge.localTokenMinter()

    @Test
    fun `accepts a token minted while the injected clock is frozen in the past`() {
        val jwt = decoder.decode(minter.mintForHuman("demo@example.com"))

        assertThat(jwt.getClaimAsString("email")).isEqualTo("demo@example.com")
    }

    @Test
    fun `rejects a token once it has expired by the injected clock`() {
        val token = minter.mintForHuman("demo@example.com", ttl = Duration.ofMinutes(5))
        clock.advance(Duration.ofMinutes(10))

        assertThatThrownBy { decoder.decode(token) }.isInstanceOf(JwtValidationException::class.java)
    }
}
