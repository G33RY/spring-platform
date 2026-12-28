package hu.gergoimre.platform.web.security

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.PrincipalKind
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.core.MethodParameter
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder

class AppPrincipalArgumentResolverTest {
    private val resolver = AppPrincipalArgumentResolver()

    @AfterEach
    fun clearContext() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `supports only an AppPrincipal parameter`() {
        val appPrincipalParam = mockk<MethodParameter> { every { parameterType } returns AppPrincipal::class.java }
        val stringParam = mockk<MethodParameter> { every { parameterType } returns String::class.java }

        assertThat(resolver.supportsParameter(appPrincipalParam)).isTrue()
        assertThat(resolver.supportsParameter(stringParam)).isFalse()
    }

    @Test
    fun `resolves the AppPrincipal from the security context`() {
        val principal = AppPrincipal(subject = "user-1", kind = PrincipalKind.HUMAN)
        SecurityContextHolder.getContext().authentication = TestingAuthenticationToken(principal, null)

        val resolved = resolver.resolveArgument(mockk(), null, mockk(), null)

        assertThat(resolved).isEqualTo(principal)
    }

    @Test
    fun `throws when there is no AppPrincipal on the security context`() {
        assertThatThrownBy { resolver.resolveArgument(mockk(), null, mockk(), null) }
            .isInstanceOf(IllegalStateException::class.java)
    }
}
