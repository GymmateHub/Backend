package com.gymmate;

import com.gymmate.identity.internal.application.LoginAttemptService;
import com.gymmate.notification.internal.application.EmailSuppressionService;
import com.gymmate.notification.internal.domain.SuppressionReason;
import com.gymmate.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Every way to get a verification code tells the user when their address can't receive it. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@DisplayName("Verification codes to suppressed addresses")
class SuppressedEmailOtpIntegrationTest extends PostgresIntegrationTest {

    private static final String PASSWORD = "Str0ng!Passw0rd#1";
    private static final String MESSAGE = "We can't deliver email to this address";

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EmailSuppressionService suppressionService;
    @Autowired PasswordEncoder passwordEncoder;
    /** Counts attempts in Redis, which these tests run without. */
    @MockitoBean LoginAttemptService loginAttemptService;

    private final String email = "user-" + UUID.randomUUID() + "@example.com";

    @BeforeEach
    void suppress() {
        suppressionService.suppressPermanent(email, SuppressionReason.PERMANENT_BOUNCE, "Permanent", "General",
                null, null, null);
    }

    @Test
    @DisplayName("registration is refused and creates no account")
    void registration() throws Exception {
        post("/api/auth/register/owner", """
                {"email":"%s","password":"%s","firstName":"Ada","lastName":"Obi"}""".formatted(email, PASSWORD))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString(MESSAGE)));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email)).isZero();
    }

    @Test
    @DisplayName("resending a code is refused")
    void resend() throws Exception {
        post("/api/auth/register/resend-otp", "{\"userId\":\"%s\"}".formatted(unverifiedUser()))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString(MESSAGE)));
    }

    @Test
    @DisplayName("signing in unverified says why there is no code, but only with the right password")
    void signIn() throws Exception {
        unverifiedUser();

        post("/api/auth/login", "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString(MESSAGE)));
        post("/api/auth/login", "{\"email\":\"%s\",\"password\":\"Wr0ng!Passw0rd#1\"}".formatted(email))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(not(containsString(MESSAGE))));
    }

    private ResultActions post(String path, String body) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post(path)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private UUID unverifiedUser() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, email, first_name, last_name, role, status, email_verified, password_hash)
                VALUES (?, ?, 'Ada', 'Obi', 'GYM_OWNER', 'INACTIVE', false, ?)
                """, id, email, passwordEncoder.encode(PASSWORD));
        return id;
    }
}
