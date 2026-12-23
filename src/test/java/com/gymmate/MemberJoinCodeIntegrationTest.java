package com.gymmate;

import com.gymmate.identity.api.spi.GymDirectory;
import com.gymmate.identity.internal.application.PasswordPolicyService;
import com.gymmate.identity.internal.application.TotpService;
import com.gymmate.notification.internal.application.EmailService;
import com.gymmate.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The member app checks a join code before a member types their details: the public lookup names
 * the gym the code leads to, and registering with the same code puts the member in that gym, which
 * is also the gym their sign-in token carries, in an organisation with several gyms.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class MemberJoinCodeIntegrationTest extends PostgresIntegrationTest {

    private static final String JOIN_CODE = "/api/auth/register/join-code";

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired GymDirectory gymDirectory;
    // The concrete class: other beans inject EmailService itself, so a mock of the interface would not fit them.
    @MockitoBean EmailService emailService;
    // Both keep their state in Redis, which these tests don't run.
    @MockitoBean PasswordPolicyService passwordPolicy;
    @MockitoBean TotpService totpService;

    UUID orgId;
    String code;
    UUID mainGymId;
    UUID branchGymId;

    @BeforeEach
    void seed() {
        when(passwordPolicy.validatePassword(anyString(), any()))
                .thenReturn(new PasswordPolicyService.PasswordValidationResult(true, List.of()));
        when(totpService.generateOtp(anyString())).thenReturn("123456");

        orgId = UUID.randomUUID();
        code = "kink-" + orgId.toString().substring(0, 8);
        mainGymId = UUID.randomUUID();
        branchGymId = UUID.randomUUID();
        jdbc.update("INSERT INTO organisations (id, name, slug) VALUES (?, 'Kemi''s Organisation', ?)", orgId, code);
        // The branch is inserted first but opened later: members join the oldest gym, whatever the row order.
        jdbc.update("""
                INSERT INTO gyms (id, organisation_id, name, slug, created_at)
                VALUES (?, ?, 'Gym Kink Ikeja', ?, now() - interval '1 day')
                """, branchGymId, orgId, "ikeja-" + branchGymId);
        jdbc.update("""
                INSERT INTO gyms (id, organisation_id, name, slug, created_at)
                VALUES (?, ?, 'Gym Kink', ?, now() - interval '30 days')
                """, mainGymId, orgId, "main-" + mainGymId);
    }

    @Test
    void anyoneCanLookUpACode_andSeesTheGymTheyWouldJoin() throws Exception {
        mockMvc.perform(get(JOIN_CODE).param("code", " " + code.toUpperCase() + " "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value(code))
                .andExpect(jsonPath("$.data.gymName").value("Gym Kink"))
                .andExpect(jsonPath("$.data.logoUrl").doesNotExist())
                // Never the organisation's name: it defaults to the owner's first name.
                .andExpect(jsonPath("$.data.organisationName").doesNotExist());
    }

    @Test
    void theLookupShowsTheGymsBrand() throws Exception {
        jdbc.update("""
                INSERT INTO whitelabel_settings (organisation_id, brand_name, logo_url)
                VALUES (?, 'Kink Fitness', 'https://cdn.example.com/kink.png')
                """, orgId);

        mockMvc.perform(get(JOIN_CODE).param("code", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.gymName").value("Kink Fitness"))
                .andExpect(jsonPath("$.data.logoUrl").value("https://cdn.example.com/kink.png"));
    }

    @Test
    void anUnknownCodeIsNotFound() throws Exception {
        mockMvc.perform(get(JOIN_CODE).param("code", "gym-kink-" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("We couldn't find a gym with that join code."));
    }

    @Test
    void aCodeWhoseGymsAreSuspendedCannotBeUsed() throws Exception {
        jdbc.update("UPDATE gyms SET subscription_status = 'SUSPENDED' WHERE organisation_id = ?", orgId);

        mockMvc.perform(get(JOIN_CODE).param("code", code))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aMissingCodeIsABadRequest() throws Exception {
        mockMvc.perform(get(JOIN_CODE)).andExpect(status().isBadRequest());
        mockMvc.perform(get(JOIN_CODE).param("code", "  ")).andExpect(status().isBadRequest());
    }

    @Test
    void registeringWithTheCode_joinsTheGymTheLookupShowed() throws Exception {
        String email = "ada-" + UUID.randomUUID() + "@example.test";
        mockMvc.perform(post("/api/auth/register/member").contentType(MediaType.APPLICATION_JSON).content("""
                        {"gymSlug":"%s","firstName":"Ada","lastName":"Obi","email":"%s","password":"Kettle!Bell#2026swing"}
                        """.formatted(code, email)))
                .andExpect(status().isCreated());

        UUID memberGym = jdbc.queryForObject("""
                SELECT m.gym_id FROM members m JOIN users u ON u.id = m.user_id WHERE u.email = ?
                """, UUID.class, email);
        assertThat(memberGym).isEqualTo(mainGymId);
        assertThat(gymDirectory.findDefaultActiveGymId(orgId, null)).contains(mainGymId);
    }

    @Test
    void registeringWithAnUnknownCodeSaysSo() throws Exception {
        mockMvc.perform(post("/api/auth/register/member").contentType(MediaType.APPLICATION_JSON).content("""
                        {"gymSlug":"gym-kink-nowhere","firstName":"Ada","lastName":"Obi","email":"ada@example.test","password":"Kettle!Bell#2026swing"}
                        """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("We couldn't find a gym with that join code."));
    }
}
