package com.gymmate;

import com.gymmate.identity.internal.application.PasswordPolicyService;
import com.gymmate.identity.internal.application.TotpService;
import com.gymmate.notification.internal.application.EmailService;
import com.gymmate.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Owner sign-up takes what the dashboard's form sends: fields exactly as typed (a phone keyboard adds a
 * space after an autocompleted word) and optional fields left empty as "".
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@DisplayName("Owner sign-up input")
class OwnerRegistrationInputIntegrationTest extends PostgresIntegrationTest {

    private static final String PASSWORD = "Str0ng!Passw0rd#1";

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    // The concrete class: other beans inject EmailService itself, so a mock of the interface would not fit them.
    @MockitoBean EmailService emailService;
    // Both keep their state in Redis, which these tests don't run.
    @MockitoBean PasswordPolicyService passwordPolicy;
    @MockitoBean TotpService totpService;

    private final String email = "owner-" + UUID.randomUUID() + "@example.com";

    @BeforeEach
    void setUp() {
        when(passwordPolicy.validatePassword(anyString(), any()))
                .thenReturn(new PasswordPolicyService.PasswordValidationResult(true, List.of()));
        when(totpService.generateOtp(anyString())).thenReturn("123456");
    }

    @Test
    @DisplayName("spaces around and inside fields are not unsafe HTML, and the ends are trimmed")
    void spaces() throws Exception {
        register("""
                {"email":" %s ","password":"%s","firstName":"Kemi ","lastName":" Ade","phone":"+2348012345678 ",
                 "organisationName":"Café Fitness Zürich ","gymName":"Café  Fitness ","timezone":"Africa/Lagos ",
                 "country":"Nigeria "}""".formatted(email, PASSWORD))
                .andExpect(status().isCreated());

        assertThat(owner()).containsEntry("first_name", "Kemi").containsEntry("last_name", "Ade")
                .containsEntry("phone", "+2348012345678");
        assertThat(organisation()).containsEntry("name", "Café Fitness Zürich");
        assertThat(gym()).containsEntry("name", "Café  Fitness");
    }

    @Test
    @DisplayName("optional fields left empty count as not given")
    void emptyOptionalFields() throws Exception {
        register("""
                {"email":"%s","password":"%s","firstName":"Kemi","lastName":"Ade","phone":"",
                 "organisationName":"","gymName":"  ","timezone":"","country":""}""".formatted(email, PASSWORD))
                .andExpect(status().isCreated());

        assertThat(owner().get("phone")).isNull();
        assertThat(organisation()).containsEntry("name", "Kemi's Organisation");
        assertThat(gym()).containsEntry("name", "Kemi's Gym");
    }

    @Test
    @DisplayName("markup is still refused")
    void markup() throws Exception {
        register("""
                {"email":"%s","password":"%s","firstName":"Kemi","lastName":"Ade",
                 "organisationName":" <b>Gym</b> "}""".formatted(email, PASSWORD))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("unsafe HTML")));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email)).isZero();
    }

    private ResultActions register(String body) throws Exception {
        return mockMvc.perform(post("/api/auth/register/owner").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private Map<String, Object> owner() {
        return jdbc.queryForMap("SELECT first_name, last_name, phone, organisation_id FROM users WHERE email = ?", email);
    }

    private Map<String, Object> organisation() {
        return jdbc.queryForMap("SELECT name FROM organisations WHERE id = ?", owner().get("organisation_id"));
    }

    private Map<String, Object> gym() {
        return jdbc.queryForMap("SELECT name FROM gyms WHERE organisation_id = ?", owner().get("organisation_id"));
    }
}
