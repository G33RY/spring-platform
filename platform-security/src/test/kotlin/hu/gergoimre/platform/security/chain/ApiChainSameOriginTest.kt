package hu.gergoimre.platform.security.chain

import hu.gergoimre.platform.security.edge.LocalTokenMinter
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpHeaders
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

private const val SEC_FETCH_SITE = "Sec-Fetch-Site"

@SpringBootTest(classes = [ChainTestApp::class], webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = [
        CHAIN_TEST_EDGE_LOCAL,
        CHAIN_TEST_NO_DATASOURCE,
        "platform.security.csrf.same-origin=true",
        "platform.security.cors.allowed-origins=https://app.example.com",
    ],
)
class ApiChainSameOriginTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

    private fun authenticated(request: MockHttpServletRequestBuilder) =
        request.header(HttpHeaders.AUTHORIZATION, "Bearer ${localTokenMinter.mintForHuman("reader@example.com")}")

    @Test
    fun `a cross-site write is rejected even with valid credentials`() {
        mockMvc
            .perform(authenticated(post("/api/open").header(SEC_FETCH_SITE, "cross-site")))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("request.cross_site_rejected"))
    }

    @Test
    fun `a same-site write from a sibling subdomain is rejected too`() {
        mockMvc
            .perform(authenticated(post("/api/open").header(SEC_FETCH_SITE, "same-site")))
            .andExpect(status().isForbidden)
    }

    @Test
    fun `a same-origin write passes`() {
        mockMvc
            .perform(authenticated(post("/api/open").header(SEC_FETCH_SITE, "same-origin")))
            .andExpect(status().isOk)
    }

    @Test
    fun `a write from a trusted CORS origin passes even though it is cross-site`() {
        mockMvc
            .perform(
                authenticated(
                    post("/api/open")
                        .header(SEC_FETCH_SITE, "cross-site")
                        .header(HttpHeaders.ORIGIN, "https://app.example.com"),
                ),
            ).andExpect(status().isOk)
    }

    @Test
    fun `without Sec-Fetch-Site a write passes only from a configured origin, not from the Host it arrived on`() {
        mockMvc
            .perform(authenticated(post("/api/open").header(HttpHeaders.ORIGIN, "null")))
            .andExpect(status().isForbidden)
        mockMvc
            .perform(
                authenticated(
                    post("/api/open")
                        .header(HttpHeaders.HOST, "localhost")
                        .header(HttpHeaders.ORIGIN, "http://localhost"),
                ),
            ).andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("request.cross_site_rejected"))
        mockMvc
            .perform(
                authenticated(
                    post("/api/open")
                        .header(HttpHeaders.HOST, "localhost")
                        .header(HttpHeaders.ORIGIN, "https://app.example.com"),
                ),
            ).andExpect(status().isOk)
    }

    @Test
    fun `a request with no browser headers is not a browser and passes`() {
        mockMvc.perform(authenticated(post("/api/open"))).andExpect(status().isOk)
    }

    @Test
    fun `a cross-site read is not affected`() {
        mockMvc
            .perform(authenticated(get("/api/open").header(SEC_FETCH_SITE, "cross-site")))
            .andExpect(status().isOk)
    }
}

/** The `local` edge takes a bearer token only the application's code adds, so the check is off by default. */
@SpringBootTest(classes = [ChainTestApp::class], webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = [CHAIN_TEST_EDGE_LOCAL, CHAIN_TEST_NO_DATASOURCE])
class ApiChainSameOriginDefaultTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

    @Test
    fun `on the local edge a cross-site write reaches the endpoint`() {
        val token = localTokenMinter.mintForHuman("reader@example.com")

        mockMvc
            .perform(
                post("/api/open")
                    .header(SEC_FETCH_SITE, "cross-site")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $token"),
            ).andExpect(status().isOk)
    }
}

/**
 * No origins configured, behind a proxy that rewrites `Host` and reports the public one in
 * `X-Forwarded-Host`: with `server.forward-headers-strategy`, the request's own host is
 * the public one.
 */
@SpringBootTest(classes = [ChainTestApp::class], webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = [
        CHAIN_TEST_EDGE_LOCAL,
        CHAIN_TEST_NO_DATASOURCE,
        "platform.security.csrf.same-origin=true",
        "server.forward-headers-strategy=framework",
    ],
)
class ApiChainSameOriginForwardedHostTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

    private fun proxied(origin: String) =
        post("/api/open")
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${localTokenMinter.mintForHuman("reader@example.com")}")
            .header(HttpHeaders.HOST, "app-internal:8080")
            .header("X-Forwarded-Host", "app.example.com")
            .header("X-Forwarded-Proto", "https")
            .header(HttpHeaders.ORIGIN, origin)

    @Test
    fun `without Sec-Fetch-Site a write from the forwarded public origin passes`() {
        mockMvc.perform(proxied("https://app.example.com")).andExpect(status().isOk)
    }

    @Test
    fun `without Sec-Fetch-Site a write from the internal Host's origin is rejected`() {
        mockMvc
            .perform(proxied("http://app-internal:8080"))
            .andExpect(status().isForbidden)
    }
}

/**
 * One configured element listing several origins, as `allowed-origins: ["${BROWSER_ORIGINS}"]`
 * gives: CORS splits it at the commas, and the same-origin check must read the same origins.
 */
@SpringBootTest(classes = [ChainTestApp::class], webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = [
        CHAIN_TEST_EDGE_LOCAL,
        CHAIN_TEST_NO_DATASOURCE,
        "platform.security.csrf.same-origin=true",
        "platform.security.cors.allowed-origins[0]=https://api.example.com, https://app.example.com/",
    ],
)
class ApiChainSameOriginCommaDelimitedOriginsTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

    private fun olderBrowserWrite(origin: String) =
        post("/api/open")
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${localTokenMinter.mintForHuman("reader@example.com")}")
            .header(HttpHeaders.HOST, "api.example.com")
            .header(HttpHeaders.ORIGIN, origin)

    @Test
    fun `without Sec-Fetch-Site a write from each origin in a comma-delimited entry passes`() {
        mockMvc.perform(olderBrowserWrite("https://api.example.com")).andExpect(status().isOk)
        mockMvc.perform(olderBrowserWrite("https://app.example.com")).andExpect(status().isOk)
    }

    @Test
    fun `without Sec-Fetch-Site a write from an origin not in the comma-delimited entry is rejected`() {
        mockMvc.perform(olderBrowserWrite("https://evil.example")).andExpect(status().isForbidden)
    }
}
