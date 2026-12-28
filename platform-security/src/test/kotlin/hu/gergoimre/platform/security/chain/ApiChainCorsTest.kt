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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@SpringBootTest(classes = [ChainTestApp::class], webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = [
        CHAIN_TEST_EDGE_LOCAL,
        CHAIN_TEST_NO_DATASOURCE,
        "platform.security.cors.allowed-origins=https://app.example.com",
    ],
)
class ApiChainCorsTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

    @Test
    fun `a request from an origin that is not allowed is rejected as a problem`() {
        val token = localTokenMinter.mintForHuman("reader@example.com")

        mockMvc
            .perform(
                post("/api/open")
                    .header(HttpHeaders.ORIGIN, "https://evil.example")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $token"),
            ).andExpect(status().isForbidden)
            .andExpect(content().contentType("application/problem+json;charset=UTF-8"))
            .andExpect(jsonPath("$.code").value("request.cors_rejected"))
            .andExpect(jsonPath("$.status").value(403))
    }

    @Test
    fun `a preflight from an allowed origin passes`() {
        mockMvc
            .perform(
                options("/api/open")
                    .header(HttpHeaders.ORIGIN, "https://app.example.com")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://app.example.com"))
    }

    @Test
    fun `a request from an allowed origin reaches the endpoint`() {
        val token = localTokenMinter.mintForHuman("reader@example.com")

        mockMvc
            .perform(
                post("/api/open")
                    .header(HttpHeaders.ORIGIN, "https://app.example.com")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $token"),
            ).andExpect(status().isOk)
            .andExpect(content().string("written"))
    }
}
