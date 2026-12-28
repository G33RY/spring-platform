package hu.gergoimre.platform.security.edge

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.PrincipalKind
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.jwt.Jwt
import java.time.Instant

/**
 * The composite edge's whole point: a Cloudflare Access assertion and a Google identity
 * token for the same person must land on the same [AppPrincipal] through the same
 * [PrincipalDirectory] entry. `email` is the identity key both paths key on - Access
 * asserts it directly, and Google's `sub` (an opaque per-account subject id, deliberately
 * NOT used here) is ignored in favor of its `email` claim, exactly as
 * [CloudflareAccessPrincipalConverter] already does for the Cloudflare path.
 */
class CompositeIdentityResolutionTest {
    private val directory = mockk<PrincipalDirectory>()
    private val converter = CloudflareAccessPrincipalConverter(directory)

    @Test
    fun `a cloudflare-shaped and a google-shaped token for the same email resolve to the same principal`() {
        val principal = AppPrincipal(subject = "alice@example.com", kind = PrincipalKind.HUMAN)
        every { directory.findHumanByEmail("alice@example.com") } returns principal

        val cloudflareToken = handJwt(mapOf("sub" to "alice@example.com", "email" to "alice@example.com"))
        val googleToken =
            handJwt(
                mapOf(
                    "sub" to "108234567890123456789",
                    "email" to "alice@example.com",
                    "aud" to "web-client.apps.googleusercontent.com",
                ),
            )

        val fromCloudflare = converter.convert(cloudflareToken).principal
        val fromGoogle = converter.convert(googleToken).principal

        assertThat(fromCloudflare).isSameAs(principal)
        assertThat(fromGoogle).isSameAs(principal)
        verify(exactly = 2) { directory.findHumanByEmail("alice@example.com") }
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
