package com.gymmate.identity;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.gymmate.support.PostgresIntegrationTest;
import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.LoginAttemptService;
import com.gymmate.identity.internal.application.PasswordPolicyService;
import com.gymmate.identity.internal.application.port.UserRepository;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.notification.internal.application.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A member added by staff gets into the app with emailed login details: the temporary password
 * only buys a one-use token to choose a new password, and the chosen password then signs in.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class MemberLoginDetailsIntegrationTest extends PostgresIntegrationTest {

    private static final Pattern TEMPORARY_PASSWORD = Pattern.compile("[a-z2-9]{5}-[a-z2-9]{5}-[a-z2-9]{5}");
    private static final String NEW_PASSWORD = "Kettle!Bell#2026swing";

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired JwtService jwtService;
    @Autowired ObjectMapper json;
    // The concrete class: other beans inject EmailService itself, so a mock of the interface would not fit them.
    @MockitoBean EmailService emailApi;
    // Both keep their state in Redis, which these tests don't run.
    @MockitoBean LoginAttemptService loginAttempts;
    @MockitoBean PasswordPolicyService passwordPolicy;

    UUID gymId;
    UUID memberId;
    UUID memberUserId;
    String memberEmail;
    String membershipNumber;
    User owner;
    User rivalOwner;
    UUID rivalGymId;

    @BeforeEach
    void seed() {
        when(passwordPolicy.validatePassword(anyString(), any()))
                .thenReturn(new PasswordPolicyService.PasswordValidationResult(true, List.of()));
        UUID org = seedOrganisation("Iron Temple");
        gymId = seedGym(org, "Iron Temple Lekki");
        owner = seedUser(org, "GYM_OWNER", "owner");

        memberUserId = UUID.randomUUID();
        memberEmail = "ada-" + memberUserId + "@test.local";
        jdbc.update("""
                INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified, password_hash)
                VALUES (?, ?, ?, 'Ada', 'Lovelace', 'MEMBER', 'ACTIVE', true, 'not-a-real-hash')
                """, memberUserId, org, memberEmail);
        memberId = UUID.randomUUID();
        membershipNumber = "IT-" + memberId.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO members (id, user_id, organisation_id, gym_id, membership_number, join_date, status)
                VALUES (?, ?, ?, ?, ?, current_date, 'ACTIVE')
                """, memberId, memberUserId, org, gymId, membershipNumber);

        UUID rivalOrg = seedOrganisation("Rival");
        rivalGymId = seedGym(rivalOrg, "Rival Gym");
        rivalOwner = seedUser(rivalOrg, "GYM_OWNER", "rival");
    }

    @Test
    void temporaryPasswordLeadsToTheMembersOwnPassword() throws Exception {
        JsonNode sent = data(mockMvc.perform(as(owner, gymId, post("/api/members/" + memberId + "/invite")))
                .andExpect(status().isOk()).andReturn());
        assertThat(sent.get("email").asText()).isEqualTo(memberEmail);
        assertThat(sent.get("expiresAt").asText()).isNotBlank();

        String temporaryPassword = temporaryPasswordFromEmail();
        assertThat(jdbc.queryForObject("SELECT must_change_password FROM users WHERE id = ?", Boolean.class, memberUserId))
                .isTrue();

        // The temporary password signs in only far enough to choose a new one.
        JsonNode pending = data(login(memberEmail, temporaryPassword).andExpect(status().isOk()).andReturn());
        assertThat(pending.get("passwordChangeRequired").asBoolean()).isTrue();
        assertThat(pending.get("accessToken").isNull()).isTrue();
        assertThat(pending.get("refreshToken").isNull()).isTrue();
        String changeToken = pending.get("passwordChangeToken").asText();
        assertThat(changeToken).isNotBlank();

        // The temporary password goes into the history, so the policy refuses it as the new one.
        verify(passwordPolicy).addToPasswordHistory(eq(memberUserId), anyString());

        mockMvc.perform(post("/api/auth/password-reset/confirm").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", changeToken, "newPassword", NEW_PASSWORD))))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT must_change_password FROM users WHERE id = ?", Boolean.class, memberUserId))
                .isFalse();

        JsonNode signedIn = data(login(memberEmail, NEW_PASSWORD).andExpect(status().isOk()).andReturn());
        assertThat(signedIn.get("passwordChangeRequired").asBoolean()).isFalse();
        assertThat(signedIn.get("accessToken").asText()).isNotBlank();
        assertThat(signedIn.get("passwordChangeToken").isNull()).isTrue();

        login(memberEmail, temporaryPassword).andExpect(status().isUnauthorized());
    }

    @Test
    void sendingAgainAtOnceIsRefusedAndTheFirstPasswordStillWorks() throws Exception {
        mockMvc.perform(as(owner, gymId, post("/api/members/" + memberId + "/invite"))).andExpect(status().isOk());
        String first = temporaryPasswordFromEmail();

        mockMvc.perform(as(owner, gymId, post("/api/members/" + memberId + "/invite")))
                .andExpect(status().isTooManyRequests());

        JsonNode pending = data(login(memberEmail, first).andExpect(status().isOk()).andReturn());
        assertThat(pending.get("passwordChangeRequired").asBoolean()).isTrue();
    }

    @Test
    void expiredTemporaryPasswordIsRejectedWithAClearMessage() throws Exception {
        mockMvc.perform(as(owner, gymId, post("/api/members/" + memberId + "/invite"))).andExpect(status().isOk());
        String temporaryPassword = temporaryPasswordFromEmail();
        jdbc.update("UPDATE users SET temporary_password_expires_at = now() - interval '1 minute' WHERE id = ?",
                memberUserId);

        MvcResult result = login(memberEmail, temporaryPassword).andExpect(status().isBadRequest()).andReturn();
        assertThat(result.getResponse().getContentAsString()).contains("temporary password has expired");
    }

    @Test
    void anotherOrganisationCannotSendLoginDetails() throws Exception {
        mockMvc.perform(as(rivalOwner, rivalGymId, post("/api/members/" + memberId + "/invite")))
                .andExpect(status().isNotFound());

        verify(emailApi, never()).sendHtmlEmail(anyString(), anyString(), anyString());
        assertThat(jdbc.queryForObject("SELECT must_change_password FROM users WHERE id = ?", Boolean.class, memberUserId))
                .isFalse();
    }

    @Test
    void membersListShowsAppAccess() throws Exception {
        JsonNode before = data(mockMvc.perform(as(owner, gymId,
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/members/" + memberId)))
                .andExpect(status().isOk()).andReturn());
        assertThat(before.get("lastLoginAt").isNull()).isTrue();
        assertThat(before.get("passwordChangeRequired").asBoolean()).isFalse();

        mockMvc.perform(as(owner, gymId, post("/api/members/" + memberId + "/invite"))).andExpect(status().isOk());

        JsonNode after = data(mockMvc.perform(as(owner, gymId,
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/members/" + memberId)))
                .andExpect(status().isOk()).andReturn());
        assertThat(after.get("passwordChangeRequired").asBoolean()).isTrue();
    }

    // ---- helpers ----

    private String temporaryPasswordFromEmail() {
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(emailApi, org.mockito.Mockito.atLeastOnce()).sendHtmlEmail(eq(memberEmail), anyString(), body.capture());
        String html = body.getValue();
        assertThat(html).contains("Iron Temple Lekki").contains(memberEmail).contains(membershipNumber)
                // The landing page stands in for the app's store pages until they exist.
                .contains("href=\"https://gymmatehub.com\"");
        Matcher matcher = TEMPORARY_PASSWORD.matcher(html);
        assertThat(matcher.find()).as("temporary password in the email").isTrue();
        return matcher.group();
    }

    private org.springframework.test.web.servlet.ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "password", password))));
    }

    private JsonNode data(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString()).get("data");
    }

    private MockHttpServletRequestBuilder as(User user, UUID gym, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + jwtService.generateToken(user, gym));
    }

    private UUID seedOrganisation(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO organisations (id, name, slug) VALUES (?, ?, ?)", id, name, "org-" + id);
        jdbc.update("""
                INSERT INTO subscriptions (organisation_id, tier_id, status, current_period_start, current_period_end)
                SELECT ?, id, 'ACTIVE', now(), now() + interval '30 days' FROM subscription_tiers WHERE name = 'starter'
                """, id);
        return id;
    }

    private UUID seedGym(UUID orgId, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug) VALUES (?, ?, ?, ?)", id, orgId, name, "gym-" + id);
        return id;
    }

    private User seedUser(UUID orgId, String role, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified)
                VALUES (?, ?, ?, ?, 'Owner', ?, 'ACTIVE', true)
                """, id, orgId, name + "-" + id + "@test.local", name, role);
        return userRepository.findById(id).orElseThrow();
    }
}
