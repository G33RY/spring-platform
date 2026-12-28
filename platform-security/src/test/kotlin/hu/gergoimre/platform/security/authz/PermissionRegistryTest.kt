package hu.gergoimre.platform.security.authz

import hu.gergoimre.platform.core.security.Permission
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.mvc.method.RequestMappingInfo
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping

private enum class TestPermission(
    override val authority: String,
) : Permission {
    READ("test:read"),
}

private class AnnotatedEndpoint {
    @HasAuthority("test:unmapped")
    @Suppress("FunctionOnlyReturningConstant") // never invoked - only its annotation is read via reflection
    fun handle(): String = "unused"
}

class PermissionRegistryTest {
    private val noArgs = DefaultApplicationArguments()

    @Test
    fun `passes when every role_permissions authority and endpoint authority is declared`() {
        val registry =
            registryWith(
                grantedAuthorities = setOf("test:read"),
                handlerMethods = emptyMap(),
            )

        assertThatCode { registry.run(noArgs) }.doesNotThrowAnyException()
    }

    @Test
    fun `refuses to start on an undeclared authority in role_permissions`() {
        val registry =
            registryWith(
                grantedAuthorities = setOf("test:read", "test:unknown"),
                handlerMethods = emptyMap(),
            )

        assertThatThrownBy { registry.run(noArgs) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("test:unknown")
    }

    @Test
    fun `refuses to start on an undeclared authority on a mapped endpoint`() {
        val method = AnnotatedEndpoint::class.java.getDeclaredMethod("handle")
        val handlerMethod = HandlerMethod(AnnotatedEndpoint(), method)
        val mappingInfo = RequestMappingInfo.paths("/unmapped").build()
        val registry =
            registryWith(
                grantedAuthorities = emptySet(),
                handlerMethods = mapOf(mappingInfo to handlerMethod),
            )

        assertThatThrownBy { registry.run(noArgs) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("test:unmapped")
    }

    @Test
    fun `does not warn about a declared permission no role currently grants`() {
        // TestPermission.READ ("test:read") is known but never referenced by
        // role_permissions here - this must not be treated as a failure.
        val registry =
            registryWith(
                grantedAuthorities = emptySet(),
                handlerMethods = emptyMap(),
            )

        assertThatCode { registry.run(noArgs) }.doesNotThrowAnyException()
    }

    private fun registryWith(
        grantedAuthorities: Set<String>,
        handlerMethods: Map<RequestMappingInfo, HandlerMethod>,
    ): PermissionRegistry {
        val roleAuthorityReader =
            mockk<RoleAuthorityReader> { every { allGrantedAuthorities() } returns grantedAuthorities }
        val handlerMapping =
            mockk<RequestMappingHandlerMapping> { every { this@mockk.handlerMethods } returns handlerMethods }
        val sets = listOf(PermissionSet(TestPermission.entries))
        return PermissionRegistry(sets, roleAuthorityReader, handlerMapping)
    }
}
