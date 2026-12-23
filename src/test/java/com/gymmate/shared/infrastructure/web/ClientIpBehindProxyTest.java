package com.gymmate.shared.infrastructure.web;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** A real Tomcat with production's forwarded-header setting. The test plays the reverse proxy. */
@DisplayName("The visitor's address behind the reverse proxy")
class ClientIpBehindProxyTest {

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, PropertyPlaceholderAutoConfiguration.class})
    @Import(ClientIpFilter.class)
    static class App {
        @Bean
        ServletRegistrationBean<HttpServlet> echo() {
            return new ServletRegistrationBean<>(new HttpServlet() {
                @Override
                protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
                    response.getWriter().print(request.getRemoteAddr() + " " + request.isSecure());
                }
            }, "/");
        }
    }

    private static ConfigurableApplicationContext app;

    @BeforeAll
    static void start() {
        app = new SpringApplicationBuilder(App.class).run(
                "--spring.config.name=none", "--server.port=0", "--server.forward-headers-strategy=native",
                "--app.security.cloudflare-ranges=162.158.0.0/15");
    }

    @AfterAll
    static void stop() {
        if (app != null) app.close();
    }

    @ParameterizedTest(name = "X-Forwarded-For {0} with CF-Connecting-IP {1}: {2}")
    @CsvSource({
            // The proxy replaces the header with Cloudflare's address, or adds to what came in.
            "'162.158.10.4', 203.0.113.7, 203.0.113.7",
            "'1.1.1.1, 203.0.113.7, 162.158.10.4', 203.0.113.7, 203.0.113.7",
            // Straight to the server, round Cloudflare, with both headers faked.
            "'1.1.1.1, 198.51.100.20', 9.9.9.9, 198.51.100.20",
            "'162.158.10.4, 198.51.100.20', 9.9.9.9, 198.51.100.20",
    })
    @DisplayName("can't be chosen by the caller")
    void cannotBeFaked(String forwardedFor, String cfConnectingIp, String expected) throws Exception {
        String port = app.getEnvironment().getProperty("local.server.port");
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/"))
                        .header("X-Forwarded-For", forwardedFor).header("X-Forwarded-Proto", "https")
                        .header("CF-Connecting-IP", cfConnectingIp).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.body()).isEqualTo(expected + " true");
    }
}
