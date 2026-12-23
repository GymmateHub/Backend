package com.gymmate.identity;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /api/trainers/team (members read their gym's trainers without pay or employment details)
 * and the staff-only trainer reads, which now need members:view, end to end against the real
 * trainers and users tables.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class TrainerTeamIntegrationTest extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final List<String> TEAM_FIELDS = List.of(
            "id", "firstName", "lastName", "profilePhotoUrl", "bio", "specializations", "certifications",
            "acceptingClients");

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired JwtService jwtService;

    UUID orgId;
    UUID gymId;
    User member;
    UUID zaraTrainerId;
    UUID zaraUserId;
    UUID amyBrownTrainerId;
    UUID amyZedTrainerId;
    UUID rivalOrgId;
    UUID rivalGymId;

    @BeforeEach
    void seed() {
        orgId = seedOrganisation("Acme");
        gymId = seedGym(orgId, "Acme Lekki");
        member = seedUser(orgId, "MEMBER", "Mo", "Member", "ACTIVE", null);

        zaraUserId = seedUser(orgId, "TRAINER", "Zara", "Adams", "ACTIVE", "https://cdn.acme.test/zara.jpg").getId();
        zaraTrainerId = seedTrainer(orgId, zaraUserId, true, true, "Strength coach",
                new String[]{"Strength", "HIIT"},
                "[{\"name\": \"NASM CPT\", \"issuer\": \"NASM\", \"year\": 2020}, \"CPR / AED\", 7, {\"title\": \"x\"}]");
        amyBrownTrainerId = seedTrainer(orgId,
                seedUser(orgId, "TRAINER", "Amy", "Brown", "ACTIVE", null).getId(),
                true, false, null, null, "not json");
        // Lowercase first name: the order ignores case, then falls back to the last name.
        amyZedTrainerId = seedTrainer(orgId,
                seedUser(orgId, "TRAINER", "amy", "Zed", "ACTIVE", null).getId(),
                true, true, "Yoga", new String[]{"Yoga"}, "[]");

        // Not on the team: a deactivated trainer profile, and a trainer whose account is suspended.
        seedTrainer(orgId, seedUser(orgId, "TRAINER", "Dan", "Deactivated", "ACTIVE", null).getId(),
                false, false, null, null, "[]");
        seedTrainer(orgId, seedUser(orgId, "TRAINER", "Sam", "Suspended", "SUSPENDED", null).getId(),
                true, true, null, null, "[]");

        rivalOrgId = seedOrganisation("Rival");
        rivalGymId = seedGym(rivalOrgId, "Rival Gym");
        seedTrainer(rivalOrgId, seedUser(rivalOrgId, "TRAINER", "Rita", "Rival", "ACTIVE", null).getId(),
                true, true, "Rival coach", new String[]{"Boxing"}, "[\"Rival cert\"]");
    }

    // ---- GET /api/trainers/team ----

    @Test
    void member_readsActiveTrainersOfTheirOrganisation_sortedByFirstThenLastName() throws Exception {
        mockMvc.perform(as(member, get("/api/trainers/team")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data", hasSize(3)))
                .andExpect(jsonPath("$.data[*].id", contains(
                        amyBrownTrainerId.toString(), amyZedTrainerId.toString(), zaraTrainerId.toString())))
                .andExpect(jsonPath("$.data[*].firstName", contains("Amy", "amy", "Zara")))
                .andExpect(jsonPath("$.data[*].lastName", contains("Brown", "Zed", "Adams")));
    }

    @Test
    void member_getsOnlyTheSafeFields() throws Exception {
        String body = mockMvc.perform(as(member, get("/api/trainers/team")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode team = JSON.readTree(body).get("data");
        for (JsonNode trainer : team) {
            assertThat(new ArrayList<>(trainer.propertyNames())).containsExactlyInAnyOrderElementsOf(TEAM_FIELDS);
        }
        assertThat(body).doesNotContain("commissionRate", "hourlyRate", "hireDate", "employmentType",
                "defaultAvailability", "userId", "email", "phone", "active\"")
                // The seeded pay, commission, hire date and availability values.
                .doesNotContain("55.5", "12.75", "2021-03-04", "full_time", "09:00-12:00")
                .doesNotContain(zaraUserId.toString())
                .doesNotContain("Rival", "Rita", "Deactivated", "Suspended");

        JsonNode zara = team.get(2);
        assertThat(zara.get("id").asString()).isEqualTo(zaraTrainerId.toString());
        assertThat(zara.get("profilePhotoUrl").asString()).isEqualTo("https://cdn.acme.test/zara.jpg");
        assertThat(zara.get("bio").asString()).isEqualTo("Strength coach");
        assertThat(strings(zara.get("specializations"))).containsExactly("Strength", "HIIT");
        assertThat(strings(zara.get("certifications"))).containsExactly("NASM CPT", "CPR / AED");
        assertThat(zara.get("acceptingClients").asBoolean()).isTrue();

        // No specializations and malformed certifications both come back as empty arrays.
        JsonNode amyBrown = team.get(0);
        assertThat(amyBrown.get("specializations").isArray()).isTrue();
        assertThat(amyBrown.get("specializations")).isEmpty();
        assertThat(amyBrown.get("certifications").isArray()).isTrue();
        assertThat(amyBrown.get("certifications")).isEmpty();
        assertThat(amyBrown.get("acceptingClients").asBoolean()).isFalse();
        assertThat(amyBrown.get("bio").isNull()).isTrue();
    }

    @Test
    void theTeamIdIsTheTrainerIdThatSchedulesHoldAsTrainerId() throws Exception {
        // Schedules are listed through their class's category, so seed all three.
        UUID categoryId = UUID.randomUUID();
        jdbc.update("INSERT INTO class_categories (id, organisation_id, gym_id, name) VALUES (?, ?, ?, 'Cardio')",
                categoryId, orgId, gymId);
        UUID classId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO classes (id, organisation_id, gym_id, category_id, name, duration_minutes)
                VALUES (?, ?, ?, ?, 'Spin', 45)
                """, classId, orgId, gymId, categoryId);
        jdbc.update("""
                INSERT INTO class_schedules (id, organisation_id, gym_id, class_id, trainer_id, start_time, end_time)
                VALUES (?, ?, ?, ?, ?, now() + interval '1 day', now() + interval '1 day 45 minutes')
                """, UUID.randomUUID(), orgId, gymId, classId, zaraTrainerId);

        String schedules = mockMvc.perform(as(member, get("/api/class-schedules/gym/" + gymId)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String trainerId = JSON.readTree(schedules).get("data").get(0).get("trainerId").asString();

        mockMvc.perform(as(member, get("/api/trainers/team")))
                .andExpect(jsonPath("$.data[?(@.id == '" + trainerId + "')].firstName", contains("Zara")));
        assertThat(trainerId).isEqualTo(zaraTrainerId.toString()).isNotEqualTo(zaraUserId.toString());
    }

    @Test
    void aMemberOfAnotherOrganisation_seesOnlyTheirTeam() throws Exception {
        User rivalMember = seedUser(rivalOrgId, "MEMBER", "Ron", "Rival", "ACTIVE", null);

        String body = mockMvc.perform(as(rivalMember, rivalGymId, get("/api/trainers/team")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].firstName", contains("Rita")))
                .andExpect(jsonPath("$.data[0].certifications", contains("Rival cert")))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("Zara", "Amy", "amy");
    }

    @Test
    void staffCanReadTheTeamToo() throws Exception {
        User staff = seedUser(orgId, "STAFF", "Stu", "Staff", "ACTIVE", null);
        mockMvc.perform(as(staff, get("/api/trainers/team")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(3)));
    }

    @Test
    void anonymousCallers_areRejected() throws Exception {
        mockMvc.perform(get("/api/trainers/team")).andExpect(status().isUnauthorized());
    }

    @Test
    void isDocumentedInTheOpenApiDocument() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/trainers/team'].get.summary").value("Get my gym's trainers"));
    }

    // ---- the staff trainer reads: members:view ----

    @Test
    void member_isForbiddenFromTheStaffTrainerReads() throws Exception {
        for (String path : List.of("/api/trainers", "/api/trainers/available", "/api/trainers/" + zaraTrainerId,
                "/api/trainers/user/" + zaraUserId)) {
            String body = mockMvc.perform(as(member, get(path)))
                    .andExpect(status().isForbidden())
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).as(path).doesNotContain("hourlyRate", "commissionRate", "55.5");
        }
    }

    @Test
    void everyStaffRole_stillReadsTrainersWithPayDetails() throws Exception {
        for (String role : List.of("GYM_OWNER", "MANAGER", "STAFF", "TRAINER")) {
            User colleague = seedUser(orgId, role, "C", role, "ACTIVE", null);
            mockMvc.perform(as(colleague, get("/api/trainers")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[?(@.id == '" + zaraTrainerId + "')].hourlyRate", contains(55.5)));
            mockMvc.perform(as(colleague, get("/api/trainers/available"))).andExpect(status().isOk());
            mockMvc.perform(as(colleague, get("/api/trainers/" + zaraTrainerId)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.commissionRate").value(12.75));
            mockMvc.perform(as(colleague, get("/api/trainers/user/" + zaraUserId))).andExpect(status().isOk());
        }
    }

    // ---- /api/trainers/user/{userId}/profile ----

    private static final String PROFILE = """
            {"profilePhotoUrl": " https://cdn.acme.test/new.jpg ", "bio": "Powerlifting coach",
             "specializations": ["Strength", "strength", "Boxing"], "certifications": ["UKSCA", "First aid"]}
            """;

    @Test
    void aTrainerReplacesTheirOwnProfile_andMembersSeeIt() throws Exception {
        User zara = userRepository.findById(zaraUserId).orElseThrow();
        String body = mockMvc.perform(as(zara, put(profileOf(zaraUserId))).content(PROFILE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bio").value("Powerlifting coach"))
                .andReturn().getResponse().getContentAsString();
        assertThat(new ArrayList<>(JSON.readTree(body).get("data").propertyNames()))
                .containsExactlyInAnyOrderElementsOf(TEAM_FIELDS);

        mockMvc.perform(as(member, get("/api/trainers/team")))
                .andExpect(jsonPath("$.data[2].profilePhotoUrl").value("https://cdn.acme.test/new.jpg"))
                .andExpect(jsonPath("$.data[2].bio").value("Powerlifting coach"))
                .andExpect(jsonPath("$.data[2].specializations", contains("Strength", "Boxing")))
                .andExpect(jsonPath("$.data[2].certifications", contains("UKSCA", "First aid")));
        // Pay is untouched.
        assertThat(jdbc.queryForObject("SELECT hourly_rate FROM trainers WHERE id = ?", BigDecimal.class,
                zaraTrainerId)).isEqualByComparingTo("55.50");
    }

    @Test
    void anOwnerEditsAndClearsAnyTrainersProfile() throws Exception {
        User owner = seedUser(orgId, "GYM_OWNER", "Olu", "Owner", "ACTIVE", null);
        mockMvc.perform(as(owner, put(profileOf(zaraUserId)))
                        .content("{\"profilePhotoUrl\": \"\", \"bio\": null, \"specializations\": [], \"certifications\": []}"))
                .andExpect(status().isOk());
        mockMvc.perform(as(owner, get(profileOf(zaraUserId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profilePhotoUrl").value(nullValue()))
                .andExpect(jsonPath("$.data.bio").value(nullValue()))
                .andExpect(jsonPath("$.data.specializations", hasSize(0)))
                .andExpect(jsonPath("$.data.certifications", hasSize(0)));
    }

    @Test
    void noOneElseEditsAProfile() throws Exception {
        for (String role : List.of("TRAINER", "MANAGER", "STAFF", "MEMBER")) {
            User colleague = seedUser(orgId, role, "C", role, "ACTIVE", null);
            mockMvc.perform(as(colleague, put(profileOf(zaraUserId))).content(PROFILE))
                    .andExpect(status().isForbidden());
        }
        User manager = seedUser(orgId, "MANAGER", "Max", "Manager", "ACTIVE", null);
        mockMvc.perform(as(manager, get(profileOf(zaraUserId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bio").value("Strength coach"));
    }

    @Test
    void anotherOrganisationsTrainerReadsAsMissing() throws Exception {
        User rivalOwner = seedUser(rivalOrgId, "GYM_OWNER", "Rex", "Rival", "ACTIVE", null);
        mockMvc.perform(as(rivalOwner, rivalGymId, get(profileOf(zaraUserId)))).andExpect(status().isNotFound());
        mockMvc.perform(as(rivalOwner, rivalGymId, put(profileOf(zaraUserId))).content(PROFILE))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT bio FROM trainers WHERE id = ?", String.class, zaraTrainerId))
                .isEqualTo("Strength coach");
    }

    @Test
    void aBadProfileIsRefusedWithTheReason() throws Exception {
        User zara = userRepository.findById(zaraUserId).orElseThrow();
        mockMvc.perform(as(zara, put(profileOf(zaraUserId))).content(PROFILE.replace("https://", "http://")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("profilePhotoUrl must be an https:// URL"));
        mockMvc.perform(as(zara, put(profileOf(zaraUserId))).content("{\"bio\": \"Only this\"}"))
                .andExpect(status().isBadRequest());
    }

    private static String profileOf(UUID userId) {
        return "/api/trainers/user/" + userId + "/profile";
    }

    // ---- helpers ----

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(value -> values.add(value.asString()));
        return values;
    }

    private UUID seedTrainer(UUID organisationId, UUID userId, boolean active, boolean acceptingClients, String bio,
                             String[] specializations, String certifications) {
        UUID id = UUID.randomUUID();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO trainers (id, organisation_id, user_id, specializations, bio, hourly_rate,
                        commission_rate, certifications, default_availability, hire_date, employment_type,
                        is_accepting_clients, is_active)
                    VALUES (?, ?, ?, ?, ?, 55.50, 12.75, ?::jsonb, '{"mon": ["09:00-12:00"]}'::jsonb,
                        DATE '2021-03-04', 'full_time', ?, ?)
                    """);
            statement.setObject(1, id);
            statement.setObject(2, organisationId);
            statement.setObject(3, userId);
            statement.setArray(4, specializations == null ? null : connection.createArrayOf("text", specializations));
            statement.setString(5, bio);
            // Malformed JSON can't be stored in a jsonb column; store it as a JSON string instead,
            // which is just as unreadable as a list of certifications.
            statement.setString(6, isJson(certifications) ? certifications : JSON.writeValueAsString(certifications));
            statement.setBoolean(7, acceptingClients);
            statement.setBoolean(8, active);
            return statement;
        });
        return id;
    }

    private static boolean isJson(String value) {
        try {
            JSON.readTree(value);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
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
        jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug) VALUES (?, ?, ?, ?)",
                id, organisationId, name, "gym-" + id);
        return id;
    }

    private User seedUser(UUID organisationId, String role, String firstName, String lastName, String status,
                          String profilePhotoUrl) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified,
                    profile_photo_url, phone)
                VALUES (?, ?, ?, ?, ?, ?, ?, true, ?, '+2340000000')
                """, id, organisationId, role.toLowerCase() + "-" + id + "@test.local", firstName, lastName, role,
                status, profilePhotoUrl);
        return userRepository.findById(id).orElseThrow();
    }

    private MockHttpServletRequestBuilder as(User user, MockHttpServletRequestBuilder request) {
        return as(user, gymId, request);
    }

    /** Signed in as {@code user}, with {@code gymClaim} as the access token's gym. */
    private MockHttpServletRequestBuilder as(User user, UUID gymClaim, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + jwtService.generateToken(user, gymClaim))
                .contentType(MediaType.APPLICATION_JSON);
    }
}
