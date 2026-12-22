package com.gymmate.whitelabel;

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

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /api/whitelabel/brand end to end: the JWT and tenant filters, method security and the
 * real whitelabel_settings table. Members (self:service only) must be able to read their brand,
 * and never another organisation's.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class WhitelabelBrandIntegrationTest extends PostgresIntegrationTest {

    private static final List<String> BRAND_FIELDS = List.of(
            "brandName", "logoUrl", "primaryColor", "secondaryColor", "supportEmail", "supportPhone");

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired JwtService jwtService;

    UUID orgId;
    UUID gymId;
    User owner;
    User member;
    UUID rivalOrgId;
    UUID rivalGymId;

    @BeforeEach
    void seed() {
        orgId = seedOrganisation("Acme");
        gymId = seedGym(orgId, "Acme Lekki");
        owner = seedUser(orgId, "GYM_OWNER");
        member = seedUser(orgId, "MEMBER");

        rivalOrgId = seedOrganisation("Rival");
        rivalGymId = seedGym(rivalOrgId, "Rival Gym");
    }

    @Test
    void member_readsBrand_gymValuesOverrideOrganisationValuesFieldByField() throws Exception {
        seedBrand(orgId, null, "Acme Fitness", "https://cdn.test/acme.png", "#abc", "112233", "hello@acme.test", "+2341000");
        // Gym sets a name, primary colour and phone; leaves logo and email unset and secondary blank.
        seedBrand(orgId, gymId, "Acme Lekki", null, "#ff5500", "  ", null, "+2342000");

        mockMvc.perform(asMember(get("/api/whitelabel/brand")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.brandName").value("Acme Lekki"))
                .andExpect(jsonPath("$.data.logoUrl").value("https://cdn.test/acme.png"))
                .andExpect(jsonPath("$.data.primaryColor").value("#FF5500"))
                .andExpect(jsonPath("$.data.secondaryColor").value("#112233"))
                .andExpect(jsonPath("$.data.supportEmail").value("hello@acme.test"))
                .andExpect(jsonPath("$.data.supportPhone").value("+2342000"));
    }

    @Test
    void nothingConfigured_returns200WithEveryFieldNull() throws Exception {
        JsonNode data = brandAs(member);

        assertThat(fieldNames(data)).containsExactlyInAnyOrderElementsOf(BRAND_FIELDS);
        BRAND_FIELDS.forEach(field -> assertThat(data.get(field).isNull()).as(field).isTrue());
    }

    @Test
    void organisationOnly_isReturnedWhenTheGymHasNoSettings() throws Exception {
        seedBrand(orgId, null, "Acme Fitness", null, "0A0B0C", null, null, null);

        mockMvc.perform(asMember(get("/api/whitelabel/brand")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.brandName").value("Acme Fitness"))
                .andExpect(jsonPath("$.data.primaryColor").value("#0A0B0C"))
                .andExpect(jsonPath("$.data.logoUrl").value(nullValue()));
    }

    @Test
    void storedJunkColours_areReturnedAsNull() throws Exception {
        seedBrand(orgId, null, "Acme Fitness", null, "red", "#12345", null, null);

        mockMvc.perform(asMember(get("/api/whitelabel/brand")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.primaryColor").value(nullValue()))
                .andExpect(jsonPath("$.data.secondaryColor").value(nullValue()));
    }

    @Test
    void secretAndChannelSettings_areNeverSerialised() throws Exception {
        jdbc.update("""
                INSERT INTO whitelabel_settings (organisation_id, gym_id, brand_name, custom_domain,
                    email_footer_text, smtp_enabled, smtp_host, smtp_port, smtp_username,
                    smtp_password_encrypted, smtp_from_email, whatsapp_enabled, whatsapp_phone_number_id,
                    whatsapp_business_id, whatsapp_api_key_encrypted, newsletter_enabled,
                    newsletter_api_key_encrypted, newsletter_list_id)
                VALUES (?, NULL, 'Acme Fitness', 'brand.acme.example', 'FOOTER-TEXT', true, 'smtp.acme.test', 587,
                    'smtp-user', 'ENC-SMTP-SECRET', 'mail@acme.test', true, 'WA-PHONE-ID', 'WA-BUSINESS',
                    'ENC-WA-SECRET', true, 'ENC-NEWSLETTER-SECRET', 'LIST-1')
                """, orgId);

        String body = mockMvc.perform(asMember(get("/api/whitelabel/brand")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(fieldNames(JsonMapper.builder().build().readTree(body).get("data")))
                .containsExactlyInAnyOrderElementsOf(BRAND_FIELDS);
        assertThat(body).doesNotContainIgnoringCase("smtp")
                .doesNotContainIgnoringCase("whatsapp")
                .doesNotContainIgnoringCase("newsletter")
                .doesNotContain("SECRET", "smtp-user", "WA-PHONE-ID", "WA-BUSINESS", "LIST-1", "brand.acme.example",
                        "FOOTER-TEXT");
    }

    @Test
    void ownerCanReadTheBrandToo() throws Exception {
        seedBrand(orgId, null, "Acme Fitness", null, null, null, null, null);

        mockMvc.perform(as(owner, gymId, get("/api/whitelabel/brand")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.brandName").value("Acme Fitness"));
    }

    @Test
    void anonymousCallers_areRejected() throws Exception {
        mockMvc.perform(get("/api/whitelabel/brand")).andExpect(status().isUnauthorized());
    }

    @Test
    void isDocumentedInTheOpenApiDocument() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/whitelabel/brand'].get.summary").value("Get my gym's brand"));
    }

    // ---- gym resolution and tenant isolation ----

    @Test
    void withoutAGymClaim_theXGymIdHeaderSelectsTheGym() throws Exception {
        seedBrand(orgId, null, "Acme Fitness", null, null, null, null, null);
        seedBrand(orgId, gymId, "Acme Lekki", null, null, null, null, null);

        mockMvc.perform(as(member, null, get("/api/whitelabel/brand")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.brandName").value("Acme Fitness"));

        mockMvc.perform(as(member, null, get("/api/whitelabel/brand")).header("X-Gym-Id", gymId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.brandName").value("Acme Lekki"));
    }

    @Test
    void anotherOrganisationsGymInTheHeader_isRejected() throws Exception {
        seedBrand(rivalOrgId, null, "Rival Org Brand", null, "#000000", null, null, null);
        seedBrand(rivalOrgId, rivalGymId, "Rival Gym Brand", null, "#111111", null, null, null);

        String body = mockMvc.perform(as(member, null, get("/api/whitelabel/brand"))
                        .header("X-Gym-Id", rivalGymId.toString()))
                .andExpect(status().isForbidden())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("Rival");
    }

    @Test
    void anotherOrganisationsGymInTheToken_fallsBackToTheCallersOrganisation() throws Exception {
        seedBrand(orgId, null, "Acme Fitness", null, "#ABCDEF", null, null, null);
        seedBrand(rivalOrgId, null, "Rival Org Brand", null, "#000000", null, null, null);
        seedBrand(rivalOrgId, rivalGymId, "Rival Gym Brand", null, "#111111", "#222222", "x@rival.test", "+1");

        // A token whose gym claim points at another organisation's gym: the lookup stays in the
        // caller's organisation, so nothing of the rival's is returned.
        String body = mockMvc.perform(as(member, rivalGymId, get("/api/whitelabel/brand")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.brandName").value("Acme Fitness"))
                .andExpect(jsonPath("$.data.primaryColor").value("#ABCDEF"))
                .andExpect(jsonPath("$.data.secondaryColor").value(nullValue()))
                .andExpect(jsonPath("$.data.supportEmail").value(nullValue()))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("Rival").doesNotContain("rival");
    }

    @Test
    void aMemberOfAnotherOrganisation_neverSeesThisOrganisationsBrand() throws Exception {
        seedBrand(orgId, null, "Acme Fitness", null, null, null, null, null);
        seedBrand(orgId, gymId, "Acme Lekki", null, null, null, null, null);
        User rivalMember = seedUser(rivalOrgId, "MEMBER");

        // Even naming this organisation's gym in the token claim.
        JsonNode data = brandAs(rivalMember, gymId);

        BRAND_FIELDS.forEach(field -> assertThat(data.get(field).isNull()).as(field).isTrue());
    }

    // ---- colour validation on write ----

    @Test
    void put_rejectsColoursThatAreNotHex() throws Exception {
        for (String body : List.of(
                "{\"primaryColor\":\"red\"}",
                "{\"primaryColor\":\"#12345\"}",
                "{\"secondaryColor\":\"#GGGGGG\"}",
                "{\"secondaryColor\":\" #ABC\"}")) {
            mockMvc.perform(as(owner, gymId, put("/api/whitelabel/organisation")).content(body))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(as(owner, gymId, put("/api/whitelabel/gyms/" + gymId)).content(body))
                    .andExpect(status().isBadRequest());
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM whitelabel_settings WHERE organisation_id = ?",
                Integer.class, orgId)).isZero();
    }

    @Test
    void put_acceptsHexColoursAndTheBrandReturnsThemNormalised() throws Exception {
        mockMvc.perform(as(owner, gymId, put("/api/whitelabel/organisation"))
                        .content("{\"brandName\":\"Acme Fitness\",\"primaryColor\":\"abc\",\"secondaryColor\":\"#0a0B0c\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(asMember(get("/api/whitelabel/brand")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.brandName").value("Acme Fitness"))
                .andExpect(jsonPath("$.data.primaryColor").value("#AABBCC"))
                .andExpect(jsonPath("$.data.secondaryColor").value("#0A0B0C"));

        // An empty string clears a colour.
        mockMvc.perform(as(owner, gymId, put("/api/whitelabel/organisation")).content("{\"primaryColor\":\"\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(asMember(get("/api/whitelabel/brand")))
                .andExpect(jsonPath("$.data.primaryColor").value(nullValue()))
                .andExpect(jsonPath("$.data.secondaryColor").value("#0A0B0C"));
    }

    // ---- helpers ----

    private JsonNode brandAs(User user) throws Exception {
        return brandAs(user, gymId);
    }

    private JsonNode brandAs(User user, UUID gymClaim) throws Exception {
        String body = mockMvc.perform(as(user, gymClaim, get("/api/whitelabel/brand")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonMapper.builder().build().readTree(body).get("data");
    }

    private static List<String> fieldNames(JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }

    private void seedBrand(UUID organisationId, UUID gym, String brandName, String logoUrl, String primaryColor,
                           String secondaryColor, String supportEmail, String supportPhone) {
        jdbc.update("""
                INSERT INTO whitelabel_settings (organisation_id, gym_id, brand_name, logo_url, primary_color,
                    secondary_color, support_email, support_phone)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, organisationId, gym, brandName, logoUrl, primaryColor, secondaryColor, supportEmail, supportPhone);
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

    private User seedUser(UUID organisationId, String role) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified)
                VALUES (?, ?, ?, 'T', 'User', ?, 'ACTIVE', true)
                """, id, organisationId, role.toLowerCase() + "-" + id + "@test.local", role);
        return userRepository.findById(id).orElseThrow();
    }

    private MockHttpServletRequestBuilder asMember(MockHttpServletRequestBuilder request) {
        return as(member, gymId, request);
    }

    /** Signed in as {@code user}, with {@code gymClaim} as the access token's gym (none when null). */
    private MockHttpServletRequestBuilder as(User user, UUID gymClaim, MockHttpServletRequestBuilder request) {
        String token = gymClaim == null ? jwtService.generateToken(user) : jwtService.generateToken(user, gymClaim);
        return request.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON);
    }
}
