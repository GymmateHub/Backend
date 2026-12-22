package com.gymmate;

import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.port.UserRepository;
import com.gymmate.notification.internal.application.EmailSuppressionService;
import com.gymmate.notification.internal.domain.SuppressionReason;
import com.gymmate.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;

import java.net.URI;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The admin routes over the email suppression list, with a real Redis so rate limits are enforced. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Email suppression admin")
class EmailSuppressionAdminIntegrationTest extends PostgresIntegrationTest {

    private static final String LOOKUP = "/api/admin/email-suppressions/lookup";
    private static final String UNBLOCK = "/api/admin/email-suppressions/unblock";
    private static final String RESEND_OTP = "/api/auth/register/resend-otp";
    private static final AtomicInteger NEXT_IP = new AtomicInteger(1);

    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        REDIS.start();
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwtService;
    @Autowired UserRepository userRepository;
    @Autowired EmailSuppressionService suppressionService;

    private final String email = "user-" + UUID.randomUUID() + "@example.com";
    /** Limits also count per address, so each test calls from its own. */
    private String ip;
    private String adminToken;
    private UUID adminId;

    @BeforeEach
    void setUp() {
        ip = "10.0.0." + NEXT_IP.getAndIncrement();
        adminId = seedUser("SUPER_ADMIN");
        adminToken = token(adminId);
    }

    @Test
    @DisplayName("an admin sees why an address is blocked and unblocks it, on the record")
    void lookupAndUnblock(CapturedOutput output) throws Exception {
        block();

        call(LOOKUP, adminToken, lookupBody(email.toUpperCase()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.blocked").value(true))
                .andExpect(jsonPath("$.data.entries[0].reason").value("PERMANENT_BOUNCE"))
                .andExpect(jsonPath("$.data.entries[0].diagnostic").value("550 no such user"));

        call(UNBLOCK, adminToken, unblockBody(email)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.blocked").value(false));

        assertThat(suppressionService.isSuppressed(email)).isFalse();
        assertThat(jdbc.queryForObject("SELECT updated_by FROM email_suppressions WHERE email = ? AND NOT is_active",
                String.class, email)).isEqualTo(adminId.toString());
        assertThat(output.getAll().lines().filter(line -> line.contains("SECURITY_AUDIT") && line.contains("EMAIL_UNBLOCKED")))
                .singleElement().asString()
                .contains(email, adminId.toString(), "Mailbox was restored", "PERMANENT_BOUNCE", ip);
    }

    @Test
    @DisplayName("a new bounce after unblocking blocks the address again")
    void blocksAgain() throws Exception {
        block();
        call(UNBLOCK, adminToken, unblockBody(email)).andExpect(status().isOk());

        block();

        assertThat(suppressionService.isSuppressed(email)).isTrue();
    }

    @Test
    @DisplayName("unblocking an address that isn't blocked is a 404")
    void notBlocked() throws Exception {
        call(LOOKUP, adminToken, lookupBody(email)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.blocked").value(false));
        call(UNBLOCK, adminToken, unblockBody(email)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("a reason and a valid address are required")
    void validation() throws Exception {
        block();

        call(UNBLOCK, adminToken, lookupBody(email)).andExpect(status().isBadRequest());
        call(UNBLOCK, adminToken, unblockBody("not-an-email")).andExpect(status().isBadRequest());
        assertThat(suppressionService.isSuppressed(email)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GYM_OWNER", "MANAGER", "MEMBER"})
    @DisplayName("nobody below platform admin can use it")
    void otherRolesAreForbidden(String role) throws Exception {
        block();
        String token = token(seedUser(role));

        call(LOOKUP, token, lookupBody(email)).andExpect(status().isForbidden());
        call(UNBLOCK, token, unblockBody(email)).andExpect(status().isForbidden());
        assertThat(suppressionService.isSuppressed(email)).isTrue();
    }

    @Test
    @DisplayName("anonymous callers are turned away")
    void anonymousIsUnauthorized() throws Exception {
        mockMvc.perform(from(ip, post(UNBLOCK)).content(unblockBody(email))).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("unblocking is limited to 20 per 15 minutes, for the admin and for the network address")
    void unblockIsRateLimited() throws Exception {
        for (int i = 0; i < 20; i++) {
            call(UNBLOCK, adminToken, unblockBody(email)).andExpect(status().isNotFound());
        }
        call(UNBLOCK, adminToken, unblockBody(email)).andExpect(status().isTooManyRequests());

        String sameAddress = ip;
        ip = "10.0.1.1";
        call(UNBLOCK, adminToken, unblockBody(email)).andExpect(status().isTooManyRequests());
        ip = sameAddress;
        call(UNBLOCK, token(seedUser("SUPER_ADMIN")), unblockBody(email)).andExpect(status().isTooManyRequests());
    }

    @Test
    @DisplayName("percent-encoding the path doesn't get around a route's limit")
    void encodedPathSharesTheLimit() throws Exception {
        String body = "{\"userId\":\"%s\"}".formatted(UUID.randomUUID());
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(from(ip, post(RESEND_OTP)).content(body)).andExpect(status().isNotFound());
        }
        mockMvc.perform(from(ip, post(RESEND_OTP)).content(body)).andExpect(status().isTooManyRequests());

        mockMvc.perform(from(ip, post(URI.create("/api/auth/register/resend%2Dotp"))).content(body))
                .andExpect(status().isTooManyRequests());
    }

    private void block() {
        suppressionService.suppressPermanent(email, SuppressionReason.PERMANENT_BOUNCE, "Permanent", "General",
                "550 no such user", null, null);
    }

    private ResultActions call(String path, String token, String body) throws Exception {
        return mockMvc.perform(from(ip, post(path)).header("Authorization", "Bearer " + token).content(body));
    }

    private static MockHttpServletRequestBuilder from(String ip, MockHttpServletRequestBuilder request) {
        return request.contentType(MediaType.APPLICATION_JSON).with(r -> {
            r.setRemoteAddr(ip);
            return r;
        });
    }

    private static String lookupBody(String email) {
        return "{\"email\":\"%s\"}".formatted(email);
    }

    private static String unblockBody(String email) {
        return "{\"email\":\"%s\",\"reason\":\"Mailbox was restored\"}".formatted(email);
    }

    private String token(UUID userId) {
        return jwtService.generateToken(userRepository.findById(userId).orElseThrow());
    }

    private UUID seedUser(String role) {
        UUID organisationId = null;
        if (!"SUPER_ADMIN".equals(role)) {
            organisationId = UUID.randomUUID();
            jdbc.update("INSERT INTO organisations (id, name, slug) VALUES (?, 'Org', ?)",
                    organisationId, "org-" + organisationId);
        }
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified)
                VALUES (?, ?, ?, 'T', 'User', ?, 'ACTIVE', true)
                """, id, organisationId, "staff-" + id + "@test.local", role);
        return id;
    }
}
