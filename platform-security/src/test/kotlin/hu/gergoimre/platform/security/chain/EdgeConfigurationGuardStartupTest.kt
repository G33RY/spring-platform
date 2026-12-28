package hu.gergoimre.platform.security.chain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.WebApplicationContextRunner

/**
 * A misconfigured edge stops a real application with the guard's own message, naming
 * the property, rather than with whichever bean happened to need the edge first.
 */
class EdgeConfigurationGuardStartupTest {
    private val runner =
        WebApplicationContextRunner()
            .withUserConfiguration(ChainTestApp::class.java)
            .withPropertyValues(CHAIN_TEST_NO_DATASOURCE)

    @Test
    fun `an application with no edge configured fails naming the edge property`() {
        runner.run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).rootCause().hasMessageContaining("platform.security.edge must be set")
        }
    }

    @Test
    fun `an application with an unknown edge fails naming it`() {
        runner.withPropertyValues("platform.security.edge=bogus").run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).rootCause().hasMessageContaining("platform.security.edge=\"bogus\"")
        }
    }

    @Test
    fun `the local edge outside the local and test profiles fails naming the profiles`() {
        runner.withPropertyValues(CHAIN_TEST_EDGE_LOCAL, "spring.profiles.active=production").run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure)
                .rootCause()
                .hasMessageContaining("edge=local is only permitted with the 'local' or 'test' profile")
        }
    }
}
