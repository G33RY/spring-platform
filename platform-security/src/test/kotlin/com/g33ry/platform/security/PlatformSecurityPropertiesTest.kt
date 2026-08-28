package com.g33ry.platform.security

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PlatformSecurityPropertiesTest {
    @Test
    fun `management permitted-endpoints defaults to health, info and prometheus`() {
        assertThat(PlatformSecurityProperties().management.permittedEndpoints)
            .containsExactly("health", "info", "prometheus")
    }
}
