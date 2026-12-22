package com.gymmate;

import com.gymmate.identity.internal.infrastructure.security.PublicEndpoints;
import com.gymmate.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * The API's public surface. Calls every route in the endpoint snapshot with no token: the only
 * ones allowed to answer anything other than 401 are those listed in {@link PublicEndpoints}.
 * Adding a public route means adding it there, which makes it a visible, reviewed decision.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class PublicSurfaceIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mockMvc;

    private static String template(String path) {
        return path.replaceAll("\\{[^}]+}", "*");
    }

    private static Set<String> expectedPublic() {
        return Stream.concat(
                        Stream.of(PublicEndpoints.POST).map(p -> "POST " + p),
                        Stream.of(PublicEndpoints.GET).map(p -> "GET " + p))
                .collect(Collectors.toSet());
    }

    private static List<String> snapshotRoutes() throws Exception {
        List<String> routes = new ArrayList<>();
        try (var in = PublicSurfaceIntegrationTest.class.getResourceAsStream("/architecture/api-endpoints.snapshot")) {
            assertThat(in).as("endpoint snapshot on the classpath").isNotNull();
            new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines()
                    .map(String::trim).filter(l -> !l.isEmpty() && !l.startsWith("#")).forEach(routes::add);
        }
        return routes;
    }

    private int statusOf(String method, String path) throws Exception {
        MockHttpServletRequestBuilder req = request(org.springframework.http.HttpMethod.valueOf(method), path);
        if (!method.equals("GET") && !method.equals("DELETE")) {
            req.contentType(MediaType.APPLICATION_JSON).content("{}");
        }
        return mockMvc.perform(req).andReturn().getResponse().getStatus();
    }

    @Test
    void onlyTheListedRoutesAreReachableWithoutSigningIn() throws Exception {
        Set<String> allowed = expectedPublic();
        List<String> reachable = new ArrayList<>();
        List<String> publicRoutesSeen = new ArrayList<>();
        List<String> routes = snapshotRoutes();

        for (String route : routes) {
            String[] parts = route.split("\\s+", 2);
            String method = parts[0];
            String path = parts[1].replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
            int status = statusOf(method, path);
            boolean isPublic = allowed.contains(method + " " + template(parts[1]));
            if (isPublic) publicRoutesSeen.add(route);
            if (!isPublic && status != 401) reachable.add(route + " -> " + status);
            // A public route must get past security. The handler may still refuse (e.g. 400, 403).
            if (isPublic) assertThat(status).as("public route %s should reach its handler", route).isNotEqualTo(401);
        }

        assertThat(reachable).as("routes answering something other than 401 without a token").isEmpty();
        // every entry in the allow-list must be a real route, so the list can't silently go stale
        assertThat(publicRoutesSeen.stream().map(r -> r.split("\\s+")[0] + " " + template(r.split("\\s+", 2)[1])).collect(Collectors.toSet()))
                .as("allow-list entries that match no route in the snapshot").containsAll(allowed);
    }

    @Test
    void theApiRootAndInfoPagesRequireSignIn() throws Exception {
        // API docs are deliberately open in non-production profiles, so they are not checked here;
        // production keeps them behind platform:admin (SecurityConfig).
        for (String path : List.of("/", "/health", "/actuator", "/actuator/info", "/actuator/env", "/actuator/metrics",
                "/swagger-ui.html", "/api", "/api/users/register/gym-owner",
                "/api/auth/email-status/" + UUID.randomUUID(), "/.env")) {
            assertThat(statusOf("GET", path)).as("GET %s without a token", path).isIn(401, 403);
        }
    }

    @Test
    void theHealthProbeStaysOpenForContainerChecks() throws Exception {
        // 200 when dependencies are up; 503 when one is down (as in this test). Never 401.
        assertThat(statusOf("GET", "/actuator/health")).isIn(200, 503);
    }

    @Test
    void unknownPathsDoNotRevealWhetherARouteExists() throws Exception {
        assertThat(statusOf("GET", "/api/definitely-not-a-route")).isEqualTo(401);
        assertThat(statusOf("POST", "/api/definitely-not-a-route")).isEqualTo(401);
    }
}
