package hu.gergoimre.platform.security.edge

import hu.gergoimre.platform.security.PlatformSecurityProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.security.oauth2.jwt.BadJwtException
import java.time.Clock

/**
 * The local edge's signing key exists only inside one running application: nothing in
 * the published jar can mint a token another deployment would accept.
 */
class LocalEdgeSigningKeyTest {
    private val properties = PlatformSecurityProperties(edge = PlatformSecurityProperties.EDGE_LOCAL)

    @Test
    fun `accepts a token minted by the same application`() {
        val edge = LocalEdgeConfiguration(Clock.systemUTC(), properties)

        val jwt = edge.jwtDecoder().decode(edge.localTokenMinter().mintForHuman("demo@example.com"))

        assertThat(jwt.getClaimAsString("email")).isEqualTo("demo@example.com")
    }

    @Test
    fun `rejects a token minted by another application's local edge`() {
        val otherApplication = LocalEdgeConfiguration(Clock.systemUTC(), properties)
        val thisApplication = LocalEdgeConfiguration(Clock.systemUTC(), properties)

        val token = otherApplication.localTokenMinter().mintForHuman("demo@example.com")

        assertThatThrownBy { thisApplication.jwtDecoder().decode(token) }.isInstanceOf(BadJwtException::class.java)
    }

    @Test
    fun `ships no key file in the library`() {
        val keyFiles = PathMatchingResourcePatternResolver().getResources("classpath*:platform/security/**/*.jwk*")

        assertThat(keyFiles).isEmpty()
    }
}
