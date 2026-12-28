package hu.gergoimre.platform.core.id

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class DeterministicIdTest {
    @Test
    fun `the same namespace and id always yield the same UUID`() {
        assertThat(deterministicId("welcome-email", "account-42"))
            .isEqualTo(deterministicId("welcome-email", "account-42"))
    }

    @Test
    fun `a different id yields a different UUID`() {
        assertThat(deterministicId("welcome-email", "account-42"))
            .isNotEqualTo(deterministicId("welcome-email", "account-43"))
    }

    @Test
    fun `a different namespace yields a different UUID for the same id`() {
        assertThat(deterministicId("welcome-email", "42"))
            .isNotEqualTo(deterministicId("password-reset", "42"))
    }

    @Test
    fun `namespace and id are not naively concatenated - the delimiter is part of the input`() {
        // "ab" + ":" + "c" vs "a" + ":" + "bc" must not collide despite the same raw characters.
        assertThat(deterministicId("ab", "c")).isNotEqualTo(deterministicId("a", "bc"))
    }
}
