package com.gymmate.organisation;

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

import java.sql.Array;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The facilities owners and managers set per gym (PUT /api/gyms/{id}/facilities) and members
 * read for every location of their organisation (GET /api/gyms/active), end to end: JWT and
 * tenant filters, method security, the facilities column (V34) and the exception handler.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class GymFacilitiesIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired JwtService jwtService;

    UUID orgId;
    UUID gymId;
    UUID secondGymId;
    User owner;
    User manager;
    User member;
    UUID rivalGymId;

    @BeforeEach
    void seed() {
        orgId = seedOrganisation("Acme");
        gymId = seedGym(orgId, "Acme Lekki");
        secondGymId = seedGym(orgId, "Acme Ikeja");
        owner = seedUser(orgId, "GYM_OWNER");
        manager = seedUser(orgId, "MANAGER");
        member = seedUser(orgId, "MEMBER");

        rivalGymId = seedGym(seedOrganisation("Rival"), "Rival Gym");
        setFacilities(rivalGymId, "sauna");
    }

    @Test
    void membersReadEachLocationsOwnFacilities_andAnEmptyArrayWhenNoneAreSet() throws Exception {
        setFacilities(gymId, "showers", "swimming_pool");

        mockMvc.perform(as(member, gymId, get("/api/gyms/active")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.name == 'Acme Lekki')].facilities[*]", contains("showers", "swimming_pool")))
                .andExpect(jsonPath("$.data[?(@.name == 'Acme Ikeja')].facilities[*]", empty()))
                .andExpect(jsonPath("$.data[?(@.name == 'Acme Ikeja')].facilities").isArray())
                .andExpect(jsonPath("$.data[?(@.name == 'Rival Gym')]", empty()));
    }

    @Test
    void owner_setsEachLocationSeparately_inCatalogOrder() throws Exception {
        mockMvc.perform(as(owner, gymId, put("/api/gyms/" + gymId + "/facilities"))
                        .content("{\"facilities\": [\"parking\", \" Sauna \", \"changing_rooms\", \"sauna\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(gymId.toString()))
                .andExpect(jsonPath("$.data.facilities", contains("sauna", "changing_rooms", "parking")));

        mockMvc.perform(as(owner, gymId, put("/api/gyms/" + secondGymId + "/facilities"))
                        .content("{\"facilities\": [\"wifi\"]}"))
                .andExpect(status().isOk());

        assertThat(storedFacilities(gymId)).containsExactly("sauna", "changing_rooms", "parking");
        assertThat(storedFacilities(secondGymId)).containsExactly("wifi");
    }

    @Test
    void manager_canSetThem_andAnEmptyListClearsThem() throws Exception {
        setFacilities(gymId, "lockers");

        mockMvc.perform(as(manager, gymId, put("/api/gyms/" + gymId + "/facilities")).content("{\"facilities\": []}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.facilities", empty()));

        assertThat(storedFacilities(gymId)).isEmpty();
    }

    @Test
    void member_isForbidden() throws Exception {
        setFacilities(gymId, "lockers");

        mockMvc.perform(as(member, gymId, put("/api/gyms/" + gymId + "/facilities")).content("{\"facilities\": [\"sauna\"]}"))
                .andExpect(status().isForbidden());

        assertThat(storedFacilities(gymId)).containsExactly("lockers");
    }

    @Test
    void anonymousCallers_areRejected() throws Exception {
        mockMvc.perform(put("/api/gyms/" + gymId + "/facilities").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"facilities\": []}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void invalidLists_areRejectedWith400_andNothingIsStored() throws Exception {
        setFacilities(gymId, "lockers");
        List<String> bodies = List.of(
                "{\"facilities\": [\"sauna\", \"spa\"]}",
                "{\"facilities\": [\"  \"]}",
                "{\"facilities\": [\"sauna\", null]}",
                "{\"facilities\": null}",
                "{}",
                "{\"facilities\": \"sauna\"}");

        for (String body : bodies) {
            mockMvc.perform(as(owner, gymId, put("/api/gyms/" + gymId + "/facilities")).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }

        mockMvc.perform(as(owner, gymId, put("/api/gyms/" + gymId + "/facilities"))
                        .content("{\"facilities\": [\"sauna\", \"spa\"]}"))
                .andExpect(jsonPath("$.message").value("facilities[1] is not a known facility"));
        assertThat(storedFacilities(gymId)).containsExactly("lockers");
    }

    @Test
    void owner_cannotWriteAnotherOrganisationsGym() throws Exception {
        mockMvc.perform(as(owner, gymId, put("/api/gyms/" + rivalGymId + "/facilities"))
                        .content("{\"facilities\": [\"parking\"]}"))
                .andExpect(status().isNotFound());

        assertThat(storedFacilities(rivalGymId)).containsExactly("sauna");
    }

    @Test
    void isDocumentedInTheOpenApiDocument() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/gyms/{id}/facilities'].put.summary").value("Replace a gym's facilities"));
    }

    // ---- helpers ----

    private void setFacilities(UUID gym, String... keys) {
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("UPDATE gyms SET facilities = ? WHERE id = ?");
            statement.setArray(1, connection.createArrayOf("text", keys));
            statement.setObject(2, gym);
            return statement;
        });
    }

    private List<String> storedFacilities(UUID gym) {
        return jdbc.queryForObject("SELECT facilities FROM gyms WHERE id = ?",
                (rs, row) -> {
                    Array array = rs.getArray(1);
                    return Arrays.asList((String[]) array.getArray());
                }, gym);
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

    private UUID seedGym(UUID organisationId, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug, subscription_status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                id, organisationId, name, "gym-" + id);
        return id;
    }

    private User seedUser(UUID organisationId, String role) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified)
                VALUES (?, ?, ?, 'T', 'User', ?, 'ACTIVE', true)
                """, id, organisationId, role.toLowerCase() + "-" + id + "@test.local", role);
        return userRepository.findById(id).orElseThrow();
    }

    /** Signed in as {@code user}, with {@code gymClaim} as the access token's gym. */
    private MockHttpServletRequestBuilder as(User user, UUID gymClaim, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + jwtService.generateToken(user, gymClaim))
                .contentType(MediaType.APPLICATION_JSON);
    }
}
