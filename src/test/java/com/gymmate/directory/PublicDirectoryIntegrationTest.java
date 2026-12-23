package com.gymmate.directory;

import com.gymmate.directory.internal.application.DirectoryService;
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

import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** What anyone can and can't read from the directory without an account. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class PublicDirectoryIntegrationTest extends PostgresIntegrationTest {

    private static final String GYMS = "/api/directory/gyms";
    private static final String LISTING = "/api/organisations/current/directory-listing";

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired JwtService jwtService;
    @Autowired DirectoryService directory;

    /** Unique per test, so that searches see only this test's gyms. */
    String city;
    UUID orgId;
    UUID gymId;
    String code;

    @BeforeEach
    void seed() {
        city = "City" + UUID.randomUUID().toString().substring(0, 8);
        orgId = seedOrganisation(true);
        code = "org-" + orgId;
        gymId = seedGym(orgId, "Iron Temple", city, 30);
        directory.refresh();
    }

    @Test
    void findsListedGymsByNameAndCity_ignoringCaseAndAccents() throws Exception {
        jdbc.update("UPDATE gyms SET name = 'Témple São' WHERE id = ?", gymId);
        directory.refresh();

        for (String q : new String[]{city, "TEMPLE " + city.toLowerCase(), "sao temple " + city, " " + city + " "}) {
            search(q).andExpect(jsonPath("$.data.gyms[*].code", contains(code)))
                    .andExpect(jsonPath("$.data.hasMore").value(false));
        }
        search("palace " + city).andExpect(jsonPath("$.data.gyms", empty()));
    }

    @Test
    void wildcardsAndQuotesArePlainText() throws Exception {
        for (String q : new String[]{"%", "_", city + "%", "' OR 1=1 --", ".*", "\\"}) {
            search(q).andExpect(jsonPath("$.data.gyms[?(@.code == '" + code + "')]", empty()));
        }
    }

    @Test
    void onlyListedOrganisationsWithAnActiveGymAppear_andTheRestAllAnswerTheSame() throws Exception {
        UUID unlisted = seedOrganisation(false);
        seedGym(unlisted, "Unlisted", city, 1);
        UUID suspended = seedOrganisation(true);
        jdbc.update("UPDATE gyms SET subscription_status = 'SUSPENDED' WHERE id = ?", seedGym(suspended, "Suspended", city, 1));
        UUID closed = seedOrganisation(true);
        seedGym(closed, "Closed", city, 1);
        jdbc.update("UPDATE organisations SET is_active = false WHERE id = ?", closed);
        directory.refresh();

        search(city).andExpect(jsonPath("$.data.gyms[*].code", contains(code)));
        Set<String> answers = new TreeSet<>();
        for (String hidden : new String[]{"org-" + unlisted, "org-" + suspended, "org-" + closed, "no-such-gym", "x".repeat(300)}) {
            answers.add(mockMvc.perform(get(GYMS + "/{code}", hidden)).andExpect(status().isNotFound())
                    .andReturn().getResponse().getContentAsString().replaceAll("\"timestamp\":\"[^\"]*\"", ""));
        }
        assertThat(answers).hasSize(1);
        // Spring's firewall refuses this one before it gets here.
        mockMvc.perform(get(GYMS + "/{code}", "%")).andExpect(status().isBadRequest());
    }

    @Test
    void aGymsPageShowsWhatPeopleNeedToChoose_andNothingPrivate() throws Exception {
        jdbc.update("""
                UPDATE gyms SET contact_email = 'owner-private@x.test', contact_phone = '0800-private', email = 'gym-private@x.test',
                    phone = '0801-private', stripe_connect_account_id = 'acct_private', address = '1 Main St' WHERE id = ?
                """, gymId);
        jdbc.update("UPDATE organisations SET contact_email = 'org-private@x.test', billing_email = 'bill-private@x.test' WHERE id = ?", orgId);
        jdbc.update("""
                INSERT INTO whitelabel_settings (organisation_id, brand_name, support_email, primary_color)
                VALUES (?, 'Temple Fitness', 'hello@temple.test', '#112233')
                """, orgId);
        seedGym(orgId, "Iron Temple Annex", city, 2);
        UUID category = UUID.randomUUID();
        jdbc.update("INSERT INTO class_categories (id, organisation_id, gym_id, name) VALUES (?, ?, ?, 'Strength')", category, orgId, gymId);
        jdbc.update("INSERT INTO classes (organisation_id, gym_id, category_id, name, duration_minutes, instructions) VALUES (?, ?, ?, 'Barbell', 60, 'staff-private')", orgId, gymId, category);
        jdbc.update("INSERT INTO classes (organisation_id, gym_id, name, duration_minutes, is_active) VALUES (?, ?, 'Retired', 60, false)", orgId, gymId);
        jdbc.update("INSERT INTO membership_plans (organisation_id, gym_id, name, price, billing_cycle, stripe_price_id) VALUES (?, ?, 'Monthly', 50, 'monthly', 'price_private')", orgId, gymId);
        jdbc.update("INSERT INTO membership_plans (organisation_id, gym_id, name, price, billing_cycle, is_active) VALUES (?, ?, 'Old', 10, 'monthly', false)", orgId, gymId);
        User trainer = seedUser(orgId, "TRAINER");
        jdbc.update("INSERT INTO trainers (organisation_id, user_id, bio, hourly_rate) VALUES (?, ?, 'Lifts', 987.65)", orgId, trainer.getId());
        directory.refresh();

        String body = mockMvc.perform(get(GYMS + "/{code}", code.toUpperCase()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Temple Fitness"))
                .andExpect(jsonPath("$.data.supportEmail").value("hello@temple.test"))
                .andExpect(jsonPath("$.data.primaryColor").value("#112233"))
                .andExpect(jsonPath("$.data.location.name").value("Iron Temple"))
                .andExpect(jsonPath("$.data.location.street").value("1 Main St"))
                .andExpect(jsonPath("$.data.otherLocations[*].name", contains("Iron Temple Annex")))
                .andExpect(jsonPath("$.data.classes[*].name", contains("Barbell")))
                .andExpect(jsonPath("$.data.classes[0].category").value("Strength"))
                .andExpect(jsonPath("$.data.plans[*].name", contains("Monthly")))
                .andExpect(jsonPath("$.data.trainers[*].bio", contains("Lifts")))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("private", "987.65", trainer.getEmail(), trainer.getId().toString(),
                gymId.toString(), category.toString(), "\"id\"", "organisationId", "Id\"");

        String results = search(city).andReturn().getResponse().getContentAsString();
        assertThat(results).doesNotContain("private", gymId.toString(), "\"id\"", "Id\"");
    }

    /** A new field has to be added here on purpose before it can become public. */
    @Test
    void theFieldsAreExactlyThese() throws Exception {
        JsonNode page = JsonMapper.shared().readTree(mockMvc.perform(get(GYMS + "/{code}", code))
                .andReturn().getResponse().getContentAsString()).get("data");
        JsonNode card = JsonMapper.shared().readTree(search(city).andReturn().getResponse().getContentAsString())
                .get("data").get("gyms").get(0);

        assertThat(card.propertyNames()).containsExactlyInAnyOrder("code", "name", "logoUrl", "photoUrl", "city",
                "state", "country", "facilities", "locations");
        assertThat(page.propertyNames()).containsExactlyInAnyOrder("code", "name", "logoUrl", "primaryColor",
                "secondaryColor", "supportEmail", "supportPhone", "location", "otherLocations", "classes", "plans", "trainers");
        assertThat(page.get("location").propertyNames()).containsExactlyInAnyOrder("name", "description", "street",
                "city", "state", "postalCode", "country", "website", "currency", "businessHours", "galleryUrls", "facilities");
    }

    @Test
    void aSignedInCallerDoesNotNarrowWhatEveryoneElseSees() throws Exception {
        UUID otherOrg = seedOrganisation(false);
        UUID otherGym = seedGym(otherOrg, "Other", "Elsewhere", 1);
        User member = seedUser(otherOrg, "MEMBER");
        directory.refresh();

        // The member's request is the one that reads the directory for everybody.
        mockMvc.perform(as(member, otherGym, get(GYMS).param("q", city)))
                .andExpect(jsonPath("$.data.gyms[*].code", contains(code)));
        search(city).andExpect(jsonPath("$.data.gyms[*].code", contains(code)));
    }

    @Test
    void searchesAreLimited() throws Exception {
        mockMvc.perform(get(GYMS).param("q", "x".repeat(61))).andExpect(status().isBadRequest());
        for (String page : new String[]{"0", "-1", "51", "abc", "99999999999"}) {
            mockMvc.perform(get(GYMS).param("page", page)).andExpect(status().isBadRequest());
        }
    }

    @Test
    void resultsComeTwentyAtATime() throws Exception {
        for (int i = 0; i < 20; i++) seedGym(seedOrganisation(true), "Zen " + i, city, 1);
        directory.refresh();

        search(city).andExpect(jsonPath("$.data.gyms", hasSize(20))).andExpect(jsonPath("$.data.hasMore").value(true))
                .andExpect(jsonPath("$.data.total").doesNotExist());
        mockMvc.perform(get(GYMS).param("q", city).param("page", "2"))
                .andExpect(jsonPath("$.data.gyms", hasSize(1))).andExpect(jsonPath("$.data.hasMore").value(false));
    }

    @Test
    void onlyTheOwnerCanListOrUnlist_andItShowsAtOnce() throws Exception {
        UUID org = seedOrganisation(false);
        UUID gym = seedGym(org, "Newcomer", city, 1);
        directory.refresh();
        search("newcomer " + city).andExpect(jsonPath("$.data.gyms", empty()));

        for (String role : new String[]{"MANAGER", "STAFF", "TRAINER", "MEMBER"}) {
            mockMvc.perform(as(seedUser(org, role), gym, put(LISTING)).content("{\"listed\": true}"))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(put(LISTING).contentType(MediaType.APPLICATION_JSON).content("{\"listed\": true}"))
                .andExpect(status().isUnauthorized());

        User owner = seedUser(org, "GYM_OWNER");
        mockMvc.perform(as(owner, gym, put(LISTING)).content("{}")).andExpect(status().isBadRequest());
        mockMvc.perform(as(owner, gym, put(LISTING)).content("{\"listed\": true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.directoryListed").value(true));
        search("newcomer " + city).andExpect(jsonPath("$.data.gyms", hasSize(1)));

        mockMvc.perform(as(owner, gym, put(LISTING)).content("{\"listed\": false}")).andExpect(status().isOk());
        search("newcomer " + city).andExpect(jsonPath("$.data.gyms", empty()));
        mockMvc.perform(get(GYMS + "/org-" + org)).andExpect(status().isNotFound());
        // The other organisation is untouched.
        search(city).andExpect(jsonPath("$.data.gyms[*].code", contains(code)));
    }

    @Test
    void nothingElseUnderThePathIsPublic_andTheOldCityRouteIsGone() throws Exception {
        mockMvc.perform(post(GYMS)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(GYMS + "/" + code)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(GYMS + "/" + code + "/members")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/directory")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/gyms/city/" + city)).andExpect(status().isUnauthorized());
    }

    // ---- helpers ----

    private org.springframework.test.web.servlet.ResultActions search(String q) throws Exception {
        return mockMvc.perform(get(GYMS).param("q", q)).andExpect(status().isOk());
    }

    private UUID seedOrganisation(boolean listed) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO organisations (id, name, slug, directory_listed) VALUES (?, 'Owner-private', ?, ?)", id, "org-" + id, listed);
        jdbc.update("""
                INSERT INTO subscriptions (organisation_id, tier_id, status, current_period_start, current_period_end)
                SELECT ?, id, 'ACTIVE', now(), now() + interval '30 days' FROM subscription_tiers WHERE name = 'starter'
                """, id);
        return id;
    }

    private UUID seedGym(UUID organisationId, String name, String city, int daysOld) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO gyms (id, organisation_id, name, slug, city, subscription_status, created_at)
                VALUES (?, ?, ?, ?, ?, 'ACTIVE', now() - make_interval(days => ?))
                """, id, organisationId, name, "gym-" + id, city, daysOld);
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

    private MockHttpServletRequestBuilder as(User user, UUID gymClaim, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + jwtService.generateToken(user, gymClaim))
                .contentType(MediaType.APPLICATION_JSON);
    }
}
