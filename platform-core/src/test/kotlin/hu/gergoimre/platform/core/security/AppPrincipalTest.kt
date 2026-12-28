package hu.gergoimre.platform.core.security

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

private enum class TestPermission(
    override val authority: String,
) : Permission {
    READ("iam:account:read"),
    WRITE("iam:account:write"),
}

class AppPrincipalTest {
    @Test
    fun `has is true only for an authority actually held`() {
        val principal =
            AppPrincipal(subject = "user-1", kind = PrincipalKind.HUMAN, authorities = setOf("iam:account:read"))

        assertThat(principal.has(TestPermission.READ)).isTrue()
        assertThat(principal.has(TestPermission.WRITE)).isFalse()
    }

    @Test
    fun `attribute returns null when the key is absent`() {
        val principal = AppPrincipal(subject = "user-1", kind = PrincipalKind.HUMAN)

        assertThat(principal.attribute("tenant")).isNull()
    }

    @Test
    fun `attribute returns the value when present`() {
        val principal =
            AppPrincipal(subject = "user-1", kind = PrincipalKind.HUMAN, attributes = mapOf("tenant" to "acme"))

        assertThat(principal.attribute("tenant")).isEqualTo("acme")
    }

    @Test
    fun `requireAttribute returns the value when present`() {
        val principal =
            AppPrincipal(subject = "user-1", kind = PrincipalKind.HUMAN, attributes = mapOf("tenant" to "acme"))

        assertThat(principal.requireAttribute("tenant")).isEqualTo("acme")
    }

    @Test
    fun `requireAttribute throws when the key is absent`() {
        val principal = AppPrincipal(subject = "user-1", kind = PrincipalKind.HUMAN)

        assertThatThrownBy { principal.requireAttribute("tenant") }
            .isInstanceOf(NoSuchElementException::class.java)
            .hasMessageContaining("tenant")
    }

    @Test
    fun `toString masks the subject and never prints attribute values`() {
        val principal =
            AppPrincipal(
                subject = "alice@example.com",
                kind = PrincipalKind.HUMAN,
                attributes = mapOf("tenant" to "acme-secret-id"),
            )

        val rendered = principal.toString()

        assertThat(rendered).doesNotContain("alice@example.com")
        assertThat(rendered).doesNotContain("acme-secret-id")
        assertThat(rendered).contains("tenant")
    }

    @Test
    fun `service principals are distinguished by kind, not by a separate type`() {
        val service = AppPrincipal(subject = "svc-billing", kind = PrincipalKind.SERVICE)

        assertThat(service.kind).isEqualTo(PrincipalKind.SERVICE)
    }
}
