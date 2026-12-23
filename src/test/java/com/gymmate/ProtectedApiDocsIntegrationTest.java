package com.gymmate;

import com.gymmate.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * With APP_DOCS_PASSWORD set, the API reference is reachable by browser through HTTP Basic auth,
 * and the docs login opens nothing else.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.docs.username=docs-reader",
        "app.docs.password=correct-horse-battery-staple",
        "springdoc.api-docs.enabled=true"
})
class ProtectedApiDocsIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mockMvc;

    @Test
    void docsAskForABrowserLoginWhenNoneIsSent() throws Exception {
        mockMvc.perform(get("/scalar.html"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", org.hamcrest.Matchers.startsWith("Basic")));
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        mockMvc.perform(get("/scalar.html").with(httpBasic("docs-reader", "wrong")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/v3/api-docs").with(httpBasic("someone-else", "correct-horse-battery-staple")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rightLoginOpensThePageAndTheSpec() throws Exception {
        mockMvc.perform(get("/scalar.html").with(httpBasic("docs-reader", "correct-horse-battery-staple")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs").with(httpBasic("docs-reader", "correct-horse-battery-staple")))
                .andExpect(status().isOk());
    }

    @Test
    void docsLoginOpensNothingElse() throws Exception {
        var docs = httpBasic("docs-reader", "correct-horse-battery-staple");
        mockMvc.perform(get("/api/users/me").with(docs)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/members").with(docs)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/env").with(docs)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/v3/api-docs").with(docs)).andExpect(status().is4xxClientError());
    }
}
