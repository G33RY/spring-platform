package hu.gergoimre.platform.security.edge

import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.PlainJWT
import hu.gergoimre.platform.security.PlatformSecurityProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.oauth2.jwt.BadJwtException
import java.time.Clock

class CompositeEdgeConfigurationTest {
    @Test
    fun `builds a decoder fine when the cloudflare team-domain is missing (google-only shape)`() {
        val config = CompositeEdgeConfiguration(properties(teamDomain = null, audTag = null), Clock.systemUTC())

        assertThat(config.jwtDecoder()).isNotNull()
    }

    @Test
    fun `refuses to build a decoder when team-domain is set but the aud-tag is missing`() {
        val config = CompositeEdgeConfiguration(properties(audTag = null), Clock.systemUTC())

        assertThatThrownBy { config.jwtDecoder() }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("aud-tag")
    }

    @Test
    fun `refuses to build a decoder when no google audiences are configured`() {
        val config = CompositeEdgeConfiguration(properties(googleAudiences = emptyList()), Clock.systemUTC())

        assertThatThrownBy { config.jwtDecoder() }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("google.audiences")
    }

    @Test
    fun `refuses to build a decoder when neither access nor google is configured`() {
        val config =
            CompositeEdgeConfiguration(
                properties(teamDomain = null, audTag = null, googleAudiences = emptyList()),
                Clock.systemUTC(),
            )

        assertThatThrownBy { config.jwtDecoder() }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("google.audiences")
    }

    @Test
    fun `builds a decoder fine when every required property is set (both shape)`() {
        val config = CompositeEdgeConfiguration(properties(), Clock.systemUTC())

        assertThat(config.jwtDecoder()).isNotNull()
    }

    @Test
    fun `an access assertion header does not authenticate when access is not configured`() {
        val config = CompositeEdgeConfiguration(properties(teamDomain = null, audTag = null), Clock.systemUTC())
        val decoder = config.jwtDecoder()
        val accessShapedToken =
            PlainJWT(JWTClaimsSet.Builder().issuer("https://team.cloudflareaccess.com").build()).serialize()

        assertThatThrownBy { decoder.decode(accessShapedToken) }
            .isInstanceOf(BadJwtException::class.java)
    }

    @Test
    fun `the resolver prefers the cloudflare access header over a standard bearer header`() {
        val resolver = CompositeEdgeConfiguration(properties(), Clock.systemUTC()).bearerTokenResolver()
        val request =
            MockHttpServletRequest().apply {
                addHeader("Cf-Access-Jwt-Assertion", "cf-token")
                addHeader(HttpHeaders.AUTHORIZATION, "Bearer bearer-token")
            }

        assertThat(resolver.resolve(request)).isEqualTo("cf-token")
    }

    @Test
    fun `the resolver falls back to the standard bearer header when no cloudflare header is present`() {
        val resolver = CompositeEdgeConfiguration(properties(), Clock.systemUTC()).bearerTokenResolver()
        val request = MockHttpServletRequest().apply { addHeader(HttpHeaders.AUTHORIZATION, "Bearer bearer-token") }

        assertThat(resolver.resolve(request)).isEqualTo("bearer-token")
    }

    @Test
    fun `the resolver resolves to null when neither header is present`() {
        val resolver = CompositeEdgeConfiguration(properties(), Clock.systemUTC()).bearerTokenResolver()

        assertThat(resolver.resolve(MockHttpServletRequest())).isNull()
    }

    private fun properties(
        teamDomain: String? = "team.cloudflareaccess.com",
        audTag: String? = "aud-tag",
        googleAudiences: List<String> = listOf("web-client.apps.googleusercontent.com"),
    ): PlatformSecurityProperties =
        PlatformSecurityProperties(
            edge = PlatformSecurityProperties.EDGE_COMPOSITE,
            access = PlatformSecurityProperties.CloudflareAccess(teamDomain = teamDomain, audTag = audTag),
            google = PlatformSecurityProperties.GoogleIdentity(audiences = googleAudiences),
        )
}
