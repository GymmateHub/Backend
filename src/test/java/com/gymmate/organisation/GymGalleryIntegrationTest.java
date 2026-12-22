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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The gym details members read (GET /api/gyms/active) and the gallery owners set
 * (PUT /api/gyms/{id}/gallery), end to end: JWT and tenant filters, method security, the
 * gallery_urls column (V26) and the exception handler.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class GymGalleryIntegrationTest extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired JwtService jwtService;

    UUID orgId;
    UUID gymId;
    UUID secondGymId;
    UUID suspendedGymId;
    User owner;
    User member;
    UUID rivalOrgId;
    UUID rivalGymId;

    @BeforeEach
    void seed() {
        orgId = seedOrganisation("Acme");
        gymId = seedGym(orgId, "Acme Lekki", "ACTIVE");
        secondGymId = seedGym(orgId, "Acme Ikeja", "ACTIVE");
        suspendedGymId = seedGym(orgId, "Acme Closed", "SUSPENDED");
        owner = seedUser(orgId, "GYM_OWNER");
        member = seedUser(orgId, "MEMBER");

        rivalOrgId = seedOrganisation("Rival");
        rivalGymId = seedGym(rivalOrgId, "Rival Gym", "ACTIVE");
        setGallery(rivalGymId, "https://cdn.rival.test/1.jpg");
    }

    // ---- GET /api/gyms/active ----

    @Test
    void member_readsTheirOrganisationsActiveGymsOnly_withGalleryUrls() throws Exception {
        jdbc.update("UPDATE gyms SET description = 'Big gym', address = '1 Admiralty Way', city = 'Lagos', "
                + "contact_phone = '+2341000', business_hours = '{\"mon\":\"06:00-22:00\"}'::jsonb WHERE id = ?", gymId);
        setGallery(gymId, "https://cdn.acme.test/1.jpg", "https://cdn.acme.test/2.jpg");

        String body = mockMvc.perform(as(member, gymId, get("/api/gyms/active")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn().getResponse().getContentAsString();

        JsonNode gyms = JSON.readTree(body).get("data");
        assertThat(names(gyms)).containsExactlyInAnyOrder("Acme Lekki", "Acme Ikeja");
        assertThat(body).doesNotContain("Rival").doesNotContain("rival").doesNotContain("Acme Closed");

        JsonNode lekki = byName(gyms, "Acme Lekki");
        assertThat(lekki.get("id").asString()).isEqualTo(gymId.toString());
        assertThat(lekki.get("description").asString()).isEqualTo("Big gym");
        assertThat(lekki.get("address").get("street").asString()).isEqualTo("1 Admiralty Way");
        assertThat(lekki.get("address").get("city").asString()).isEqualTo("Lagos");
        assertThat(lekki.get("contactPhone").asString()).isEqualTo("+2341000");
        assertThat(lekki.get("businessHours").asString()).contains("06:00-22:00");
        assertThat(strings(lekki.get("galleryUrls")))
                .containsExactly("https://cdn.acme.test/1.jpg", "https://cdn.acme.test/2.jpg");

        // A gym without a gallery sends an empty array, not null or a missing field.
        JsonNode ikeja = byName(gyms, "Acme Ikeja");
        assertThat(ikeja.get("galleryUrls").isArray()).isTrue();
        assertThat(ikeja.get("galleryUrls")).isEmpty();
    }

    @Test
    void member_withAnotherOrganisationsGymInTheToken_stillReadsOnlyTheirOwnOrganisation() throws Exception {
        String body = mockMvc.perform(as(member, rivalGymId, get("/api/gyms/active")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(names(JSON.readTree(body).get("data"))).containsExactlyInAnyOrder("Acme Lekki", "Acme Ikeja");
        assertThat(body).doesNotContain("Rival");
    }

    @Test
    void aMemberOfAnotherOrganisation_readsOnlyTheirs() throws Exception {
        User rivalMember = seedUser(rivalOrgId, "MEMBER");

        mockMvc.perform(as(rivalMember, rivalGymId, get("/api/gyms/active")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].name", contains("Rival Gym")))
                .andExpect(jsonPath("$.data[0].galleryUrls", contains("https://cdn.rival.test/1.jpg")));
    }

    @Test
    void anonymousCallers_areRejected() throws Exception {
        mockMvc.perform(get("/api/gyms/active")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/gyms/" + gymId + "/gallery").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"galleryUrls\":[]}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void otherGymReads_includeTheGalleryToo() throws Exception {
        setGallery(gymId, "https://cdn.acme.test/1.jpg");

        mockMvc.perform(as(owner, gymId, get("/api/gyms/" + gymId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.galleryUrls", contains("https://cdn.acme.test/1.jpg")));
        mockMvc.perform(as(owner, gymId, get("/api/gyms/my-gyms")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.name == 'Acme Closed')].galleryUrls[*]", empty()));
    }

    // ---- PUT /api/gyms/{id}/gallery ----

    @Test
    void owner_replacesTheGallery_trimmedAndDeduplicated_andMembersSeeIt() throws Exception {
        mockMvc.perform(as(owner, gymId, put("/api/gyms/" + gymId + "/gallery")).content("""
                        {"galleryUrls": [" https://cdn.acme.test/b.jpg ", "https://cdn.acme.test/a.jpg",
                                         "https://cdn.acme.test/b.jpg"]}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(gymId.toString()))
                .andExpect(jsonPath("$.data.galleryUrls", contains("https://cdn.acme.test/b.jpg", "https://cdn.acme.test/a.jpg")));

        assertThat(storedGallery(gymId)).containsExactly("https://cdn.acme.test/b.jpg", "https://cdn.acme.test/a.jpg");

        mockMvc.perform(as(member, gymId, get("/api/gyms/active")))
                .andExpect(jsonPath("$.data[?(@.name == 'Acme Lekki')].galleryUrls[*]",
                        contains("https://cdn.acme.test/b.jpg", "https://cdn.acme.test/a.jpg")));
    }

    @Test
    void owner_canSetTwelveImages_andAnEmptyListClearsTheGallery() throws Exception {
        mockMvc.perform(as(owner, gymId, put("/api/gyms/" + gymId + "/gallery")).content(galleryBody(urls(12))))
                .andExpect(status().isOk());
        assertThat(storedGallery(gymId)).hasSize(12);

        mockMvc.perform(as(owner, gymId, put("/api/gyms/" + gymId + "/gallery")).content("{\"galleryUrls\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.galleryUrls", empty()));
        assertThat(storedGallery(gymId)).isEmpty();
    }

    @Test
    void owner_canEditAnotherGymOfTheirOrganisation() throws Exception {
        mockMvc.perform(as(owner, gymId, put("/api/gyms/" + secondGymId + "/gallery"))
                        .content("{\"galleryUrls\":[\"https://cdn.acme.test/ikeja.jpg\"]}"))
                .andExpect(status().isOk());
        assertThat(storedGallery(secondGymId)).containsExactly("https://cdn.acme.test/ikeja.jpg");
    }

    @Test
    void member_isForbidden() throws Exception {
        setGallery(gymId, "https://cdn.acme.test/keep.jpg");

        mockMvc.perform(as(member, gymId, put("/api/gyms/" + gymId + "/gallery"))
                        .content("{\"galleryUrls\":[\"https://cdn.acme.test/evil.jpg\"]}"))
                .andExpect(status().isForbidden());

        assertThat(storedGallery(gymId)).containsExactly("https://cdn.acme.test/keep.jpg");
    }

    @Test
    void invalidGalleries_areRejectedWith400_andNothingIsStored() throws Exception {
        setGallery(gymId, "https://cdn.acme.test/keep.jpg");
        String tooLong = "https://cdn.acme.test/" + "a".repeat(500);
        List<String> bodies = List.of(
                galleryBody(List.of("http://cdn.acme.test/a.jpg")),
                galleryBody(List.of("https://cdn.acme.test/ok.jpg", "javascript:alert(1)")),
                galleryBody(List.of("data:image/png;base64,AAAA")),
                galleryBody(List.of("   ")),
                galleryBody(urls(13)),
                galleryBody(List.of(tooLong)),
                "{\"galleryUrls\":[\"https://cdn.acme.test/a.jpg\", null]}",
                "{\"galleryUrls\":null}",
                "{}",
                "{\"galleryUrls\":\"https://cdn.acme.test/a.jpg\"}");

        for (String body : bodies) {
            mockMvc.perform(as(owner, gymId, put("/api/gyms/" + gymId + "/gallery")).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }

        assertThat(storedGallery(gymId)).containsExactly("https://cdn.acme.test/keep.jpg");
    }

    @Test
    void errorMessagesNameTheRule() throws Exception {
        mockMvc.perform(as(owner, gymId, put("/api/gyms/" + gymId + "/gallery"))
                        .content(galleryBody(List.of("https://cdn.acme.test/a.jpg", "http://cdn.acme.test/b.jpg"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("galleryUrls[1] must be an https:// URL"));
        mockMvc.perform(as(owner, gymId, put("/api/gyms/" + gymId + "/gallery")).content(galleryBody(urls(13))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A gallery holds at most 12 images; 13 were sent"));
    }

    @Test
    void owner_cannotWriteAnotherOrganisationsGym() throws Exception {
        mockMvc.perform(as(owner, gymId, put("/api/gyms/" + rivalGymId + "/gallery"))
                        .content("{\"galleryUrls\":[\"https://cdn.acme.test/evil.jpg\"]}"))
                .andExpect(status().isNotFound());

        assertThat(storedGallery(rivalGymId)).containsExactly("https://cdn.rival.test/1.jpg");
    }

    @Test
    void isDocumentedInTheOpenApiDocument() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/gyms/{id}/gallery'].put.summary").value("Replace a gym's photo gallery"))
                .andExpect(jsonPath("$.paths['/api/gyms/active'].get.summary").value("Get my organisation's active gyms"));
    }

    // ---- helpers ----

    private static List<String> names(JsonNode gyms) {
        List<String> names = new ArrayList<>();
        gyms.forEach(gym -> names.add(gym.get("name").asString()));
        return names;
    }

    private static JsonNode byName(JsonNode gyms, String name) {
        for (JsonNode gym : gyms) {
            if (name.equals(gym.get("name").asString())) return gym;
        }
        throw new AssertionError("no gym named " + name);
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(value -> values.add(value.asString()));
        return values;
    }

    private static List<String> urls(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> "https://cdn.acme.test/" + i + ".jpg").toList();
    }

    private static String galleryBody(List<String> urls) {
        return JSON.writeValueAsString(java.util.Map.of("galleryUrls", urls));
    }

    private void setGallery(UUID gym, String... urls) {
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("UPDATE gyms SET gallery_urls = ? WHERE id = ?");
            statement.setArray(1, connection.createArrayOf("text", urls));
            statement.setObject(2, gym);
            return statement;
        });
    }

    private List<String> storedGallery(UUID gym) {
        return jdbc.queryForObject("SELECT gallery_urls FROM gyms WHERE id = ?",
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

    private UUID seedGym(UUID organisationId, String name, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug, subscription_status) VALUES (?, ?, ?, ?, ?)",
                id, organisationId, name, "gym-" + id, status);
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
