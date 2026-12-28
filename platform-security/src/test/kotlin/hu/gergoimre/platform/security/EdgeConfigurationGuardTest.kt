package hu.gergoimre.platform.security

import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.core.env.Environment

class EdgeConfigurationGuardTest {
    @Test
    fun `boots fine with a recognized non-local edge regardless of active profiles`() {
        val environment = environmentWithProfiles("production")

        assertThatCode { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "cloudflare")) }
            .doesNotThrowAnyException()
    }

    @Test
    fun `boots fine with the composite edge regardless of active profiles`() {
        val environment = environmentWithProfiles("production")

        assertThatCode { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "composite")) }
            .doesNotThrowAnyException()
    }

    @Test
    fun `refuses to boot when edge is unset`() {
        val environment = environmentWithProfiles()

        assertThatThrownBy { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = null)) }
            .isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `refuses to boot when edge is unrecognized`() {
        val environment = environmentWithProfiles()

        assertThatThrownBy { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "bogus")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("bogus")
    }

    @Test
    fun `local edge boots fine with the local profile active`() {
        val environment = environmentWithProfiles("local")

        assertThatCode { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "local")) }
            .doesNotThrowAnyException()
    }

    @Test
    fun `local edge boots fine with the test profile active`() {
        val environment = environmentWithProfiles("test")

        assertThatCode { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "local")) }
            .doesNotThrowAnyException()
    }

    @Test
    fun `refuses to boot when the local edge is selected outside local-test profiles`() {
        val environment = environmentWithProfiles("production")

        assertThatThrownBy { EdgeConfigurationGuard(environment, PlatformSecurityProperties(edge = "local")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("local")
    }

    private fun environmentWithProfiles(vararg profiles: String): Environment =
        mockk<Environment> { every { activeProfiles } returns arrayOf(*profiles) }
}
