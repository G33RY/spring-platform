package hu.gergoimre.platform.security

import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment

class EdgeConfigurationGuardTest {
    @Test
    fun `boots fine with a recognized non-local edge regardless of active profiles`() {
        val environment = profiles("production")

        assertThatCode { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "cloudflare")) }
            .doesNotThrowAnyException()
    }

    @Test
    fun `boots fine with the composite edge regardless of active profiles`() {
        val environment = profiles("production")

        assertThatCode { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "composite")) }
            .doesNotThrowAnyException()
    }

    @Test
    fun `refuses to boot when edge is unset`() {
        val environment = profiles()

        assertThatThrownBy { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = null)) }
            .isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `refuses to boot when edge is unrecognized`() {
        val environment = profiles()

        assertThatThrownBy { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "bogus")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("bogus")
    }

    @Test
    fun `local edge boots fine with the local profile active`() {
        val environment = profiles("local")

        assertThatCode { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "local")) }
            .doesNotThrowAnyException()
    }

    @Test
    fun `local edge boots fine with the test profile active`() {
        val environment = profiles("test")

        assertThatCode { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "local")) }
            .doesNotThrowAnyException()
    }

    @Test
    fun `refuses to boot when the local edge is selected outside local-test profiles`() {
        val environment = profiles("production")

        assertThatThrownBy { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "local")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("local")
    }

    @Test
    fun `refuses to boot the oidc edge when no token audience is configured`() {
        val environment = profiles("production")

        assertThatThrownBy { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "oidc")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("spring.security.oauth2.resourceserver.jwt.audiences")
    }

    @Test
    fun `refuses to boot the oidc edge when the configured audience is blank`() {
        val environment = profiles("production").withProperty(AUDIENCES, "")

        assertThatThrownBy { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "oidc")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("spring.security.oauth2.resourceserver.jwt.audiences")
    }

    @Test
    fun `oidc edge boots fine with audiences configured as a list`() {
        val environment = profiles("production").withProperty("$AUDIENCES[0]", "orders-api")

        assertThatCode { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "oidc")) }
            .doesNotThrowAnyException()
    }

    @Test
    fun `oidc edge boots fine with audiences configured as a comma-separated value`() {
        val environment = profiles("production").withProperty(AUDIENCES, "orders-api,orders-web")

        assertThatCode { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "oidc")) }
            .doesNotThrowAnyException()
    }

    private fun profiles(vararg names: String) = MockEnvironment().apply { setActiveProfiles(*names) }

    private companion object {
        const val AUDIENCES = "spring.security.oauth2.resourceserver.jwt.audiences"
    }
}
