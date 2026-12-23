package com.gymmate;

import com.gymmate.billing.internal.application.StripePaymentService;
import com.gymmate.billing.internal.application.SubscriptionService;
import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.port.UserRepository;
import com.gymmate.identity.internal.domain.User;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Platform admins see an organisation and change its plan; its limits follow the plan. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class AdminOrganisationIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired JwtService jwtService;
    @Autowired SubscriptionService subscriptionService;
    @MockitoBean StripePaymentService stripePaymentService;

    UUID orgId;
    UUID gymId;
    User owner;
    User admin;

    @BeforeEach
    void seed() {
        orgId = UUID.randomUUID();
        gymId = UUID.randomUUID();
        jdbc.update("INSERT INTO organisations (id, name, slug) VALUES (?, 'Org', ?)", orgId, "org-" + orgId);
        jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug) VALUES (?, ?, 'Gym', ?)", gymId, orgId, "gym-" + gymId);
        UUID subscriptionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscriptions (id, organisation_id, tier_id, status, current_period_start, current_period_end)
                SELECT ?, ?, id, 'TRIAL', now() - interval '1 day', now() + interval '13 days' FROM subscription_tiers WHERE name = 'starter'
                """, subscriptionId, orgId);
        jdbc.update("""
                INSERT INTO subscription_usage (subscription_id, billing_period_start, billing_period_end, base_cost, total_cost)
                VALUES (?, now() - interval '1 day', now() + interval '13 days', 29, 29)
                """, subscriptionId);
        owner = seedUser("GYM_OWNER", orgId);
        admin = seedUser("SUPER_ADMIN", null);
    }

    @Test
    void adminSeesTheOrganisation() throws Exception {
        mockMvc.perform(as(admin, get("/api/admin/organisations/" + orgId))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.details.organisation.name").value("Org"))
                .andExpect(jsonPath("$.data.details.gymCount").value(1))
                .andExpect(jsonPath("$.data.details.maxGyms").value(1))
                .andExpect(jsonPath("$.data.subscription.tierName").value("starter"));

        mockMvc.perform(as(owner, get("/api/admin/organisations/" + orgId))).andExpect(status().isForbidden());
        mockMvc.perform(as(admin, get("/api/admin/organisations/" + UUID.randomUUID()))).andExpect(status().isNotFound());
    }

    @Test
    void changedPlanLetsTheOwnerAddAnotherGym() throws Exception {
        registerGym().andExpect(status().isBadRequest());

        changePlan(admin, "professional").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscription.tierName").value("professional"))
                .andExpect(jsonPath("$.data.subscription.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.details.maxGyms").value(3));

        assertLimits("professional", 3, 1000, 25);
        registerGym().andExpect(status().isCreated());
    }

    @Test
    void changingTwiceKeepsOneCurrentUsagePeriod() throws Exception {
        changePlan(admin, "professional").andExpect(status().isOk());
        changePlan(admin, "enterprise").andExpect(status().isOk());

        assertThat(subscriptionService.getCurrentUsage(subscriptionService.getSubscription(orgId).getId())).isNotNull();
    }

    @Test
    void planLastsAYearUnlessADateIsGiven() throws Exception {
        changePlan(admin, "professional").andExpect(status().isOk());
        assertThat(subscriptionService.getSubscription(orgId).getCurrentPeriodEnd().toLocalDate())
                .isEqualTo(LocalDateTime.now().plusYears(1).toLocalDate());

        LocalDateTime until = LocalDateTime.of(LocalDateTime.now().getYear() + 2, 3, 1, 0, 0);
        changePlan(admin, "professional", until).andExpect(status().isOk());
        assertThat(subscriptionService.getSubscription(orgId).getCurrentPeriodEnd()).isEqualTo(until);
    }

    @Test
    void organisationWithoutASubscriptionCanBeGivenOne() throws Exception {
        jdbc.update("DELETE FROM subscriptions WHERE organisation_id = ?", orgId);

        changePlan(admin, "professional").andExpect(status().isOk());

        assertLimits("professional", 3, 1000, 25);
    }

    @Test
    void ownersCannotChangeTheirOwnPlan() throws Exception {
        changePlan(owner, "professional").andExpect(status().isForbidden());
        assertLimits("starter", 1, 200, 10);
    }

    @Test
    void organisationBilledByStripeIsRefused() throws Exception {
        jdbc.update("UPDATE subscriptions SET stripe_subscription_id = ? WHERE organisation_id = ?", "sub_" + orgId, orgId);

        changePlan(admin, "professional").andExpect(status().isConflict());
        assertLimits("starter", 1, 200, 10);
    }

    @Test
    void unknownOrganisationIsNotFound() throws Exception {
        orgId = UUID.randomUUID();
        changePlan(admin, "professional").andExpect(status().isNotFound());
    }

    @Test
    void expiryMustBeInTheFuture() throws Exception {
        changePlan(admin, "professional", LocalDateTime.now().minusDays(1)).andExpect(status().isBadRequest());
    }

    @Test
    void paidUpgradeAndDowngradeMoveTheLimits() {
        subscriptionService.upgradeSubscription(orgId, "professional");
        assertLimits("professional", 3, 1000, 25);

        subscriptionService.downgradeSubscription(orgId, "starter");
        assertLimits("starter", 1, 200, 5);
    }

    @Test
    void failedPaymentLeavesTheLimitsAlone() {
        doThrow(new IllegalStateException("card declined"))
                .when(stripePaymentService).updateStripeSubscriptionTier(eq(orgId), any(), eq(true));

        assertThatThrownBy(() -> subscriptionService.upgradeSubscription(orgId, "professional"))
                .hasMessage("card declined");
        assertLimits("starter", 1, 200, 10);
    }

    private void assertLimits(String plan, int gyms, int members, int staff) {
        assertThat(jdbc.queryForMap(
                "SELECT subscription_plan, max_gyms, max_members, max_staff FROM organisations WHERE id = ?", orgId))
                .containsEntry("subscription_plan", plan).containsEntry("max_gyms", gyms)
                .containsEntry("max_members", members).containsEntry("max_staff", staff);
    }

    private ResultActions changePlan(User user, String tier) throws Exception {
        return changePlan(user, tier, null);
    }

    private ResultActions changePlan(User user, String tier, LocalDateTime expiresAt) throws Exception {
        return mockMvc.perform(as(user, put("/api/admin/organisations/" + orgId + "/plan")).content("""
                {"tierName":"%s","expiresAt":%s}
                """.formatted(tier, expiresAt == null ? "null" : "\"" + expiresAt + "\"")));
    }

    private ResultActions registerGym() throws Exception {
        return mockMvc.perform(as(owner, post("/api/gyms/register")).content("""
                {"name":"Second Gym","contactEmail":"gym2@test.local","contactPhone":"+2348000000000"}
                """));
    }

    private User seedUser(String role, UUID organisationId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified)
                VALUES (?, ?, ?, 'T', 'User', ?, 'ACTIVE', true)
                """, id, organisationId, role.toLowerCase() + "-" + id + "@test.local", role);
        return userRepository.findById(id).orElseThrow();
    }

    private MockHttpServletRequestBuilder as(User user, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + jwtService.generateToken(user, user == owner ? gymId : null))
                .contentType(MediaType.APPLICATION_JSON);
    }
}
