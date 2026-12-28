package hu.gergoimre.platform.security

import hu.gergoimre.platform.security.PlatformSecurityProperties.Csrf
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PlatformSecurityPropertiesTest {
    @Test
    fun `management permitted-endpoints defaults to health, info and prometheus`() {
        assertThat(PlatformSecurityProperties().management.permittedEndpoints)
            .containsExactly("health", "info", "prometheus")
    }

    @Test
    fun `the same-origin check defaults to on for the edges that forward browser credentials`() {
        assertThat(PlatformSecurityProperties(edge = "cloudflare").sameOriginCheckEnabled()).isTrue()
        assertThat(PlatformSecurityProperties(edge = "composite").sameOriginCheckEnabled()).isTrue()
        assertThat(PlatformSecurityProperties(edge = "oidc").sameOriginCheckEnabled()).isFalse()
        assertThat(PlatformSecurityProperties(edge = "local").sameOriginCheckEnabled()).isFalse()
    }

    @Test
    fun `an explicit same-origin setting wins over the edge default`() {
        val off = PlatformSecurityProperties(edge = "cloudflare", csrf = Csrf(sameOrigin = false))
        val on = PlatformSecurityProperties(edge = "oidc", csrf = Csrf(sameOrigin = true))

        assertThat(off.sameOriginCheckEnabled()).isFalse()
        assertThat(on.sameOriginCheckEnabled()).isTrue()
    }
}
