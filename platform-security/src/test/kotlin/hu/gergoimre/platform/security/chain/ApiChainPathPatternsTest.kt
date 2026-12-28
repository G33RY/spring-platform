package hu.gergoimre.platform.security.chain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.UnreachableFilterChainException
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

private const val SPA_CSP = "default-src 'self'"
private const val API_PATHS = "platform.security.api.path-patterns=/api/**"

/** An application's own chain for everything the API chain leaves out: an SPA with a CSP that lets it load. */
@Configuration
class SpaChainConfiguration {
    @Bean
    fun spaChain(http: HttpSecurity): SecurityFilterChain =
        http
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .headers { it.contentSecurityPolicy { csp -> csp.policyDirectives(SPA_CSP) } }
            .build()
}

/** An application chain that covers only its own paths, leaving everything else uncovered. */
@Configuration
class NarrowSpaChainConfiguration {
    @Bean
    fun narrowSpaChain(http: HttpSecurity): SecurityFilterChain =
        http
            .securityMatcher("/spa/**")
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .build()
}

@SpringBootTest(
    classes = [ChainTestApp::class, SpaChainConfiguration::class],
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = [
        CHAIN_TEST_EDGE_LOCAL,
        CHAIN_TEST_NO_DATASOURCE,
        API_PATHS,
        "platform.security.api.public-paths=/api/health",
    ],
)
class ApiChainPathPatternsTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `a path outside the API patterns is served by the application's own chain`() {
        mockMvc
            .perform(get("/"))
            .andExpect(status().isOk)
            .andExpect(header().string("Content-Security-Policy", SPA_CSP))
    }

    @Test
    fun `a path inside the API patterns still needs authentication`() {
        mockMvc
            .perform(get("/api/open"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("auth.unauthorized"))
    }

    @Test
    fun `a public API path needs no authentication but keeps the API chain's headers`() {
        mockMvc
            .perform(get("/api/health"))
            .andExpect(status().isOk)
            .andExpect(header().string("Content-Security-Policy", "default-src 'none'"))
            .andExpect(header().string("X-Frame-Options", "DENY"))
    }

    @Test
    fun `an invalid token on a public path is still rejected`() {
        mockMvc
            .perform(get("/api/health").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
            .andExpect(status().isUnauthorized)
    }
}

class ApiChainCoverageGuardTest {
    private val runner =
        WebApplicationContextRunner()
            .withUserConfiguration(ChainTestApp::class.java)
            .withPropertyValues(CHAIN_TEST_EDGE_LOCAL, CHAIN_TEST_NO_DATASOURCE, "spring.profiles.active=test")

    @Test
    fun `narrowed path patterns with no application chain refuse to boot`() {
        runner.withPropertyValues(API_PATHS).run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure)
                .isInstanceOf(IllegalStateException::class.java)
                .hasMessageContaining("platform.security.api.path-patterns")
        }
    }

    @Test
    fun `narrowed path patterns with only a narrow application chain refuse to boot`() {
        runner
            .withPropertyValues(API_PATHS)
            .withUserConfiguration(NarrowSpaChainConfiguration::class.java)
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure)
                    .isInstanceOf(IllegalStateException::class.java)
                    .hasMessageContaining("platform.security.api.path-patterns")
                    .hasMessageContaining("every request")
            }
    }

    @Test
    fun `narrowed path patterns with an application chain boot`() {
        runner
            .withPropertyValues(API_PATHS)
            .withUserConfiguration(SpaChainConfiguration::class.java)
            .run { context -> assertThat(context).hasNotFailed() }
    }

    @Test
    fun `the default patterns boot without an application chain`() {
        runner.run { context -> assertThat(context).hasNotFailed() }
    }

    @Test
    fun `with the default patterns an application chain would be shadowed, and Spring refuses to boot`() {
        runner.withUserConfiguration(SpaChainConfiguration::class.java).run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).rootCause().isInstanceOf(UnreachableFilterChainException::class.java)
        }
    }

    @Test
    fun `empty path patterns are a configuration error`() {
        runner.withPropertyValues("platform.security.api.path-patterns=").run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).rootCause().hasMessageContaining("must not be empty")
        }
    }
}
