package hu.gergoimre.platform.security.edge

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.PrincipalKind
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.jwt.Jwt
import java.time.Instant

class CloudflareAccessPrincipalConverterTest {
    private val directory = mockk<PrincipalDirectory>()
    private val converter = CloudflareAccessPrincipalConverter(directory)

    @Test
    fun `maps a human caller by the email claim`() {
        val principal = AppPrincipal(subject = "alice@example.com", kind = PrincipalKind.HUMAN)
        every { directory.findHumanByEmail("alice@example.com") } returns principal
        val jwt = handJwt(mapOf("sub" to "alice@example.com", "email" to "alice@example.com"))

        val authentication = converter.convert(jwt)

        assertThat(authentication.principal).isEqualTo(principal)
        assertThat(authentication.isAuthenticated).isTrue()
    }

    @Test
    fun `maps a service token by common_name, with an empty sub`() {
        val principal = AppPrincipal(subject = "svc-billing", kind = PrincipalKind.SERVICE)
        every { directory.findServiceClient("svc-billing") } returns principal
        val jwt = handJwt(mapOf("sub" to "", "common_name" to "svc-billing"))

        val authentication = converter.convert(jwt)

        assertThat(authentication.principal).isEqualTo(principal)
    }

    @Test
    fun `throws NotProvisionedException when the directory has no match for the email`() {
        every { directory.findHumanByEmail(any()) } returns null
        val jwt = handJwt(mapOf("sub" to "ghost@example.com", "email" to "ghost@example.com"))

        assertThatThrownBy { converter.convert(jwt) }.isInstanceOf(NotProvisionedException::class.java)
    }

    @Test
    fun `throws NotProvisionedException when the token has neither email nor common_name`() {
        val jwt = handJwt(mapOf("sub" to "whatever"))

        assertThatThrownBy { converter.convert(jwt) }.isInstanceOf(NotProvisionedException::class.java)
    }

    private fun handJwt(claims: Map<String, Any>): Jwt =
        Jwt
            .withTokenValue("token-value")
            .header("alg", "RS256")
            .claims { it.putAll(claims) }
            .issuedAt(Instant.EPOCH)
            .expiresAt(Instant.EPOCH.plusSeconds(3600))
            .build()
}
