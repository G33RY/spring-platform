package hu.gergoimre.platform.examples.invoicing

import hu.gergoimre.platform.security.edge.LocalTokenMinter
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * `GET /dev/token?email=accountant@example.com` returns a bearer token for local manual
 * testing. Exists only with the `local` profile, where the library's local edge (and its
 * committed, worthless dev key) is active; it is never part of a deployed service.
 */
@RestController
@Profile("local")
@RequestMapping("/dev/token")
class DevTokenController(
    private val minter: LocalTokenMinter,
) {
    @GetMapping
    fun token(
        @RequestParam email: String,
    ): Map<String, String> = mapOf("token" to minter.mintForHuman(email))
}

/** The library's API chain denies anything unauthenticated, so the token endpoint gets its own. */
@Configuration
@Profile("local")
class DevTokenSecurityConfiguration {
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    fun devTokenChain(http: HttpSecurity): SecurityFilterChain =
        http
            .securityMatcher("/dev/token")
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .csrf { it.disable() }
            .build()
}
