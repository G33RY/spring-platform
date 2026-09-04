package com.g33ry.platform.security.edge

import com.g33ry.platform.security.PlatformSecurityProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockHttpServletRequest

class CompositeEdgeConfigurationTest {
    @Test
    fun `refuses to build a decoder when the cloudflare team-domain is missing`() {
        val config = CompositeEdgeConfiguration(properties(teamDomain = null))

        assertThatThrownBy { config.jwtDecoder() }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("team-domain")
    }

    @Test
    fun `refuses to build a decoder when the cloudflare aud-tag is missing`() {
        val config = CompositeEdgeConfiguration(properties(audTag = null))

        assertThatThrownBy { config.jwtDecoder() }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("aud-tag")
    }

    @Test
    fun `refuses to build a decoder when no google audiences are configured`() {
        val config = CompositeEdgeConfiguration(properties(googleAudiences = emptyList()))

        assertThatThrownBy { config.jwtDecoder() }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("google.audiences")
    }

    @Test
    fun `builds a decoder fine when every required property is set`() {
        val config = CompositeEdgeConfiguration(properties())

        assertThat(config.jwtDecoder()).isNotNull()
    }

    @Test
    fun `the resolver prefers the cloudflare access header over a standard bearer header`() {
        val resolver = CompositeEdgeConfiguration(properties()).bearerTokenResolver()
        val request =
            MockHttpServletRequest().apply {
                addHeader("Cf-Access-Jwt-Assertion", "cf-token")
                addHeader(HttpHeaders.AUTHORIZATION, "Bearer bearer-token")
            }

        assertThat(resolver.resolve(request)).isEqualTo("cf-token")
    }

    @Test
    fun `the resolver falls back to the standard bearer header when no cloudflare header is present`() {
        val resolver = CompositeEdgeConfiguration(properties()).bearerTokenResolver()
        val request = MockHttpServletRequest().apply { addHeader(HttpHeaders.AUTHORIZATION, "Bearer bearer-token") }

        assertThat(resolver.resolve(request)).isEqualTo("bearer-token")
    }

    @Test
    fun `the resolver resolves to null when neither header is present`() {
        val resolver = CompositeEdgeConfiguration(properties()).bearerTokenResolver()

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
