package hu.gergoimre.platform.examples.multitenant

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.PrincipalKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder

/** Unit-tests the real MDC contributor cited in docs/tenancy.md and docs/guides/observability.md. */
class TenantRequestContextContributorTest {
    private val contributor = TenantRequestContextContributor()
    private val request = MockHttpServletRequest()

    @AfterEach
    fun clearContext() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `contributes the caller's tenant when an AppPrincipal is authenticated`() {
        val principal =
            AppPrincipal(
                subject = "acme-demo@example.com",
                kind = PrincipalKind.HUMAN,
                attributes = mapOf("tenant" to "acme"),
            )
        SecurityContextHolder.getContext().authentication = TestingAuthenticationToken(principal, null)

        assertThat(contributor.contribute(request)).isEqualTo(mapOf("tenant" to "acme"))
    }

    @Test
    fun `contributes nothing when there is no authentication`() {
        assertThat(contributor.contribute(request)).isEmpty()
    }
}
