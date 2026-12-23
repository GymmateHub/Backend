package com.gymmate.shared.infrastructure.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("ClientIpFilter")
class ClientIpFilterTest {

    private static Properties yaml(String file) {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource(file));
        return yaml.getObject();
    }

    private final ClientIpFilter filter = new ClientIpFilter(
            yaml("application.yml").getProperty("app.security.cloudflare-ranges").split(","));

    private String seenAs(String peer, String visitorHeader) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/auth/login");
        request.setRemoteAddr(peer);
        if (visitorHeader != null) request.addHeader("CF-Connecting-IP", visitorHeader);
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        return chain.getRequest().getRemoteAddr();
    }

    @ParameterizedTest(name = "from {0}: {1} is seen as {2}")
    @CsvSource({
            "162.158.10.4, 203.0.113.7, 203.0.113.7",
            "2606:4700::6810:1, 203.0.113.7, 203.0.113.7",
            "162.158.10.4, 2001:db8::1, 2001:db8:0:0:0:0:0:1",
    })
    @DisplayName("believes Cloudflare about the visitor")
    void believesCloudflare(String peer, String header, String expected) throws Exception {
        assertThat(seenAs(peer, header)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "from {0}")
    @CsvSource({"198.51.100.20", "10.0.1.5", "2001:db8::5"})
    @DisplayName("ignores the header from anyone else")
    void ignoresOthers(String peer) throws Exception {
        assertThat(seenAs(peer, "203.0.113.7")).isEqualTo(peer);
    }

    @ParameterizedTest(name = "\"{0}\"")
    @CsvSource({"localhost", "example.com", "1234", "'1.2.3.4, 5.6.7.8'", "999.1.1.1", "::zz", "':'", "''"})
    @DisplayName("keeps Cloudflare's address when the header isn't an IP address")
    void rejectsJunk(String header) throws Exception {
        assertThat(seenAs("162.158.10.4", header)).isEqualTo("162.158.10.4");
    }

    @Test
    @DisplayName("production doesn't take the caller's word for X-Forwarded-For")
    void productionUsesTomcatsReading() {
        assertThat(yaml("application-prod.yml").getProperty("server.forward-headers-strategy")).isEqualTo("native");
    }
}
