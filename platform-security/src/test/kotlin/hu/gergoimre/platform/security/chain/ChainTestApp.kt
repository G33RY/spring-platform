package hu.gergoimre.platform.security.chain

import hu.gergoimre.platform.security.FakePrincipalDirectory
import hu.gergoimre.platform.security.authz.RoleAuthorityReader
import hu.gergoimre.platform.security.edge.PrincipalDirectory
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock

@RestController
class ChainTestController {
    @GetMapping("/api/open", "/api/health", "/")
    @Suppress("FunctionOnlyReturningConstant") // fixed body: tests assert the status and which chain answered
    fun read(): String = "read"

    @PostMapping("/api/open")
    @Suppress("FunctionOnlyReturningConstant") // fixed body: tests assert the status and which chain answered
    fun write(): String = "written"
}

/**
 * A database-free application for the API chain's own behaviour (CORS, same-origin,
 * path patterns): the role table is stubbed, so no DataSource is needed. Run with the
 * properties in [CHAIN_TEST_PROPERTIES].
 */
@Configuration
@EnableAutoConfiguration
class ChainTestApp {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun principalDirectory(): PrincipalDirectory = FakePrincipalDirectory()

    @Bean
    fun roleAuthorityReader(): RoleAuthorityReader = RoleAuthorityReader { emptySet() }

    @Bean
    fun chainTestController(): ChainTestController = ChainTestController()
}

const val CHAIN_TEST_EDGE_LOCAL = "platform.security.edge=local"
const val CHAIN_TEST_NO_DATASOURCE =
    "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration"
