package hu.gergoimre.platform.observability.logging

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.PrincipalKind
import io.mockk.mockk
import jakarta.servlet.http.HttpServletRequest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder

class PrincipalRequestContextContributorTest {
    private val contributor = PrincipalRequestContextContributor()
    private val request: HttpServletRequest = mockk()

    @AfterEach
    fun clearContext() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `contributes the subject when an AppPrincipal is authenticated`() {
        val principal = AppPrincipal(subject = "user-42", kind = PrincipalKind.HUMAN)
        SecurityContextHolder.getContext().authentication = TestingAuthenticationToken(principal, null)

        val contributed = contributor.contribute(request)

        assertThat(contributed).isEqualTo(mapOf("principal.subject" to "user-42"))
    }

    @Test
    fun `contributes nothing when there is no authentication`() {
        assertThat(contributor.contribute(request)).isEmpty()
    }

    @Test
    fun `contributes nothing when the principal is not an AppPrincipal`() {
        SecurityContextHolder.getContext().authentication = TestingAuthenticationToken("plain-string-principal", null)

        assertThat(contributor.contribute(request)).isEmpty()
    }
}
