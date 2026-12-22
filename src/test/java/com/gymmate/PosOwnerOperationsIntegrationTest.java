package com.gymmate;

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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A gym owner has no row in the staff table, yet the point of sale records the acting user on
 * every sale and cash-drawer operation. Those columns used to be foreign keys to staff(id), so
 * an owner's checkout failed with a constraint violation (HTTP 409 "conflicts with existing data").
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class PosOwnerOperationsIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired JwtService jwtService;

    UUID orgId;
    UUID gymId;
    UUID ownerId;
    User owner;

    @BeforeEach
    void seedOwnerWithGym() {
        orgId = UUID.randomUUID();
        gymId = UUID.randomUUID();
        ownerId = UUID.randomUUID();
        jdbc.update("INSERT INTO organisations (id, name, slug) VALUES (?, ?, ?)",
                orgId, "POS Org", "org-" + orgId);
        jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug) VALUES (?, ?, ?, ?)",
                gymId, orgId, "POS Gym", "gym-" + gymId);
        jdbc.update("""
                INSERT INTO subscriptions (organisation_id, tier_id, status, current_period_start, current_period_end)
                SELECT ?, id, 'ACTIVE', now(), now() + interval '30 days' FROM subscription_tiers WHERE name = 'starter'
                """, orgId);
        jdbc.update("""
                INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified)
                VALUES (?, ?, ?, 'Gym', 'Owner', 'GYM_OWNER', 'ACTIVE', true)
                """, ownerId, orgId, "owner-" + ownerId + "@test.local");
        owner = userRepository.findById(ownerId).orElseThrow();
    }

    @Test
    void ownerCanCompleteACashSale_andTheSaleRecordsTheOwnerAsTheSeller() throws Exception {
        mockMvc.perform(asOwner(post("/api/pos/sales/quick"))
                        .content("""
                                {"gymId":"%s","paymentType":"CASH","amountPaid":5000,
                                 "items":[{"itemName":"Whey Protein","quantity":1,"unitPrice":5000}]}
                                """.formatted(gymId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true));

        assertThat(jdbc.queryForObject(
                "SELECT staff_id FROM pos_sales WHERE gym_id = ?", UUID.class, gymId)).isEqualTo(ownerId);
    }

    @Test
    void ownerCanOpenACashDrawer() throws Exception {
        mockMvc.perform(asOwner(post("/api/pos/drawer/open"))
                        .content("""
                                {"gymId":"%s","openingBalance":10000}
                                """.formatted(gymId)))
                .andExpect(status().is2xxSuccessful());

        assertThat(jdbc.queryForObject(
                "SELECT opened_by FROM pos_cash_drawers WHERE gym_id = ?", UUID.class, gymId)).isEqualTo(ownerId);
    }

    @Test
    void saleWithoutItemsIsAClientError() throws Exception {
        mockMvc.perform(asOwner(post("/api/pos/sales/quick"))
                        .content("""
                                {"gymId":"%s","paymentType":"CASH","items":[]}
                                """.formatted(gymId)))
                .andExpect(status().isBadRequest());
    }

    private MockHttpServletRequestBuilder asOwner(MockHttpServletRequestBuilder request) {
        return request
                .header("Authorization", "Bearer " + jwtService.generateToken(owner, gymId))
                .contentType(MediaType.APPLICATION_JSON);
    }
}
