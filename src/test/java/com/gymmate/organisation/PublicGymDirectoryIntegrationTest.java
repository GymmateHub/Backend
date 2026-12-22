package com.gymmate.organisation;

import com.gymmate.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /api/gyms/city/{city}} needs no login. For a gym created at sign-up its contact email
 * and phone are the owner's own login email and phone, so the public directory must not return
 * them, nor internal ids, and must not list gyms that are not active.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class PublicGymDirectoryIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;

    private UUID seedGym(String name, String city, String status, String contactEmail) {
        UUID orgId = UUID.randomUUID();
        UUID gymId = UUID.randomUUID();
        jdbc.update("INSERT INTO organisations (id, name, slug) VALUES (?, ?, ?)", orgId, name + " Org", "org-" + orgId);
        jdbc.update("""
                INSERT INTO gyms (id, organisation_id, name, slug, city, subscription_status, contact_email, contact_phone)
                VALUES (?, ?, ?, ?, ?, ?, ?, '+2348011110000')
                """, gymId, orgId, name, "gym-" + gymId, city, status, contactEmail);
        return gymId;
    }

    private String publicBody(String city) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/gyms/city/" + city)).andExpect(status().isOk()).andReturn();
        return result.getResponse().getContentAsString();
    }

    @Test
    void listsActiveGymsWithoutAnyLogin() throws Exception {
        String city = "Dir" + UUID.randomUUID().toString().substring(0, 6);
        seedGym("Visible Gym", city, "ACTIVE", "owner@private.test");

        assertThat(publicBody(city)).contains("Visible Gym").contains(city);
    }

    @Test
    void doesNotExposeContactDetailsOrInternalIds() throws Exception {
        String city = "Dir" + UUID.randomUUID().toString().substring(0, 6);
        seedGym("Private Contact Gym", city, "ACTIVE", "owner-login@private.test");

        String body = publicBody(city);

        assertThat(body).doesNotContain("owner-login@private.test").doesNotContain("+2348011110000");
        assertThat(body).doesNotContain("contactEmail").doesNotContain("contactPhone");
        assertThat(body).doesNotContain("organisationId").doesNotContain("\"status\"");
    }

    @Test
    void doesNotListGymsThatAreNotActive() throws Exception {
        String city = "Dir" + UUID.randomUUID().toString().substring(0, 6);
        seedGym("Suspended Gym", city, "SUSPENDED", "a@private.test");
        seedGym("Cancelled Gym", city, "CANCELLED", "b@private.test");
        seedGym("Open Gym", city, "ACTIVE", "c@private.test");

        String body = publicBody(city);

        assertThat(body).contains("Open Gym").doesNotContain("Suspended Gym").doesNotContain("Cancelled Gym");
    }

    @Test
    void unknownCityIsAnEmptyList() throws Exception {
        assertThat(publicBody("Nowhereville-" + UUID.randomUUID())).contains("\"data\":[]");
    }
}
