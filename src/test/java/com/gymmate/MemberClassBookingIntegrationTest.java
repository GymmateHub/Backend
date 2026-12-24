package com.gymmate;

import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.port.UserRepository;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.membership.api.MembershipApi;
import com.gymmate.membership.internal.application.MembershipService;
import com.gymmate.support.PostgresIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Members booking classes and joining plans, against the real tables. The membership queries
 * compared DATE columns with timestamps, which Hibernate only rejects when they run, so mocked
 * repositories never noticed that every booking and subscription failed.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class MemberClassBookingIntegrationTest extends PostgresIntegrationTest {

    /** Bookings take a Redis lock per session. */
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        REDIS.start();
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired JwtService jwtService;
    @Autowired MembershipService membershipService;
    @Autowired MembershipApi membershipApi;

    private final LocalDate today = LocalDate.now();

    UUID orgId;
    UUID gymId;
    UUID planId;
    UUID scheduleId;
    User user;
    UUID memberId;

    @BeforeEach
    void seed() {
        orgId = UUID.randomUUID();
        gymId = UUID.randomUUID();
        planId = UUID.randomUUID();
        scheduleId = UUID.randomUUID();
        jdbc.update("INSERT INTO organisations (id, name, slug) VALUES (?, 'Org', ?)", orgId, "org-" + orgId);
        jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug) VALUES (?, ?, 'Gym', ?)", gymId, orgId, "gym-" + gymId);
        jdbc.update("""
                INSERT INTO subscriptions (organisation_id, tier_id, status, current_period_start, current_period_end)
                SELECT ?, id, 'ACTIVE', now(), now() + interval '30 days' FROM subscription_tiers WHERE name = 'starter'
                """, orgId);
        jdbc.update("""
                INSERT INTO membership_plans (id, organisation_id, gym_id, name, price, billing_cycle, duration_months, class_credits)
                VALUES (?, ?, ?, 'Gold', 50, 'monthly', 1, 5)
                """, planId, orgId, gymId);
        UUID categoryId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        jdbc.update("INSERT INTO class_categories (id, organisation_id, gym_id, name) VALUES (?, ?, ?, 'Cardio')",
                categoryId, orgId, gymId);
        jdbc.update("""
                INSERT INTO classes (id, organisation_id, gym_id, category_id, name, duration_minutes, capacity)
                VALUES (?, ?, ?, ?, 'Spin', 45, 1)
                """, classId, orgId, gymId, categoryId);
        jdbc.update("""
                INSERT INTO class_schedules (id, organisation_id, gym_id, class_id, start_time, end_time)
                VALUES (?, ?, ?, ?, now() + interval '1 day', now() + interval '1 day 45 minutes')
                """, scheduleId, orgId, gymId, classId);
        user = seedUser();
        memberId = seedMember(user);
    }

    @Test
    void memberWithoutAMembership_canBook() throws Exception {
        book(user, memberId).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
    }

    @Test
    void memberJoinsAPlan_andBookingUsesOneOfItsCredits() throws Exception {
        subscribe().andExpect(status().isCreated());
        subscribe().andExpect(status().isBadRequest()); // already has an active membership

        book(user, memberId).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.creditsUsed").value(1));

        assertThat(credits()).isEqualTo(4);
    }

    @Test
    void aMembershipIsStillActiveOnItsEndDate_andNotAfter() throws Exception {
        seedMembership(today, false);
        assertThat(membershipApi.findActiveMembership(memberId)).isPresent();

        jdbc.update("UPDATE member_memberships SET end_date = ? WHERE member_id = ?", today.minusDays(1), memberId);
        assertThat(membershipApi.findActiveMembership(memberId)).isEmpty();
    }

    @Test
    void aCancelledBookingCanBeBookedAgain_butALiveOneCannot() throws Exception {
        String first = bookingId(book(user, memberId).andExpect(status().isCreated()));
        book(user, memberId).andExpect(status().isBadRequest());

        cancel(first).andExpect(status().isOk());
        String second = bookingId(book(user, memberId).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED")));
        book(user, memberId).andExpect(status().isBadRequest());

        // And again, now with several cancelled bookings behind it.
        cancel(second).andExpect(status().isOk());
        book(user, memberId).andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT booked_count FROM class_schedules WHERE id = ?", Integer.class, scheduleId))
                .isEqualTo(1);
    }

    @Test
    void aFullClassRefusesBookings_untilSomeoneCancels() throws Exception {
        User other = seedUser();
        UUID otherMemberId = seedMember(other);
        String first = bookingId(book(user, memberId));
        book(other, otherMemberId).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This class is full"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM class_bookings WHERE member_id = ?", Integer.class, otherMemberId))
                .isZero();

        cancel(first).andExpect(status().isOk());

        book(other, otherMemberId).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
    }

    @Test
    void aSessionThatHasStarted_cannotBeBooked() throws Exception {
        jdbc.update("UPDATE class_schedules SET start_time = now() - interval '2 days', end_time = now() - interval '47 hours' WHERE id = ?",
                scheduleId);
        book(user, memberId).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This class has already started"));
    }

    @Test
    void theDeskCanBookSomeoneIntoAClassThatHasStarted_untilItEnds() throws Exception {
        jdbc.update("UPDATE gyms SET timezone = 'Africa/Lagos' WHERE id = ?", gymId);
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Africa/Lagos"));
        String move = "UPDATE class_schedules SET start_time = ?, end_time = ? WHERE id = ?";
        User desk = seedUser("STAFF");

        jdbc.update(move, now.minusHours(2), now.minusHours(1), scheduleId);
        book(desk, memberId).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This class is over"));

        jdbc.update(move, now.minusMinutes(10), now.plusMinutes(35), scheduleId);
        book(user, memberId).andExpect(status().isBadRequest());
        book(desk, memberId).andExpect(status().isCreated());
    }

    @Test
    void aSessionOfAClassWithoutACategory_isListedForMembers() throws Exception {
        // The dashboard creates classes without asking for a category.
        jdbc.update("UPDATE classes SET category_id = NULL WHERE gym_id = ?", gymId);

        mockMvc.perform(as(user, get("/api/class-schedules/gym/" + gymId))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(scheduleId.toString()));
        mockMvc.perform(as(user, get("/api/class-schedules/gym/" + UUID.randomUUID()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void theFrontDeskSeesWhoBooked_andChecksThemInAndOut() throws Exception {
        User desk = seedUser("STAFF");
        String id = bookingId(book(desk, memberId).andExpect(status().isCreated()));

        mockMvc.perform(as(desk, put("/api/bookings/" + id + "/check-in"))).andExpect(status().isOk());
        mockMvc.perform(as(desk, get("/api/bookings/schedule/" + scheduleId))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].memberId").value(memberId.toString()))
                .andExpect(jsonPath("$.data[0].checkedInAt").isNotEmpty())
                .andExpect(jsonPath("$.data[0].checkedOutAt").isEmpty());

        mockMvc.perform(as(desk, put("/api/bookings/" + id + "/check-out"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));

        mockMvc.perform(as(user, get("/api/bookings/schedule/" + scheduleId))).andExpect(status().isForbidden());
    }

    @Test
    void theDailyExpiryJob_expiresOnlyMembershipsPastTheirEndDate() {
        seedMembership(today, false);
        membershipService.processExpiredMemberships();
        assertThat(membershipStatus()).isEqualTo("ACTIVE");

        jdbc.update("UPDATE member_memberships SET end_date = ? WHERE member_id = ?", today.minusDays(1), memberId);
        membershipService.processExpiredMemberships();
        assertThat(membershipStatus()).isEqualTo("EXPIRED");
    }

    @Test
    void theDailyRenewalJob_renewsMembershipsPastTheirEndDate() {
        seedMembership(today.minusDays(1), true);

        membershipService.processAutoRenewals();

        assertThat(membershipStatus()).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT end_date FROM member_memberships WHERE member_id = ?", LocalDate.class, memberId))
                .isEqualTo(today.plusMonths(1));
        assertThat(credits()).isEqualTo(5);
    }

    @Test
    void expiringMembershipsAndProjectedRevenue_areReadByDate() {
        seedMembership(today.plusDays(3), false);

        assertThat(membershipService.getExpiringMemberships(gymId, 7)).hasSize(1);
        assertThat(membershipService.getExpiringMemberships(gymId, 2)).isEmpty();
        LocalDateTime now = LocalDateTime.now();
        assertThat(membershipApi.sumProjectedRevenue(gymId, now, now.plusDays(7))).isEqualByComparingTo(BigDecimal.valueOf(50));
    }

    // ---- helpers ----

    private ResultActions book(User as, UUID forMember) throws Exception {
        return mockMvc.perform(as(as, post("/api/bookings")).content("""
                {"gymId":"%s","memberId":"%s","scheduleId":"%s"}
                """.formatted(gymId, forMember, scheduleId)));
    }

    private ResultActions cancel(String bookingId) throws Exception {
        return mockMvc.perform(as(user, put("/api/bookings/" + bookingId + "/cancel")));
    }

    private ResultActions subscribe() throws Exception {
        return mockMvc.perform(as(user, post("/api/memberships/subscribe").param("gymId", gymId.toString())).content("""
                {"memberId":"%s","planId":"%s"}
                """.formatted(memberId, planId)));
    }

    private static String bookingId(ResultActions booked) throws Exception {
        return JsonPath.read(booked.andReturn().getResponse().getContentAsString(), "$.data.id");
    }

    private MockHttpServletRequestBuilder as(User caller, MockHttpServletRequestBuilder request) {
        return request
                .header("Authorization", "Bearer " + jwtService.generateToken(caller, gymId))
                .contentType(MediaType.APPLICATION_JSON);
    }

    private User seedUser() {
        return seedUser("MEMBER");
    }

    private User seedUser(String role) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified)
                VALUES (?, ?, ?, 'Mo', 'Member', ?, 'ACTIVE', true)
                """, id, orgId, "member-" + id + "@test.local", role);
        return userRepository.findById(id).orElseThrow();
    }

    private UUID seedMember(User of) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO members (id, organisation_id, gym_id, user_id) VALUES (?, ?, ?, ?)",
                id, orgId, gymId, of.getId());
        return id;
    }

    private void seedMembership(LocalDate endDate, boolean autoRenew) {
        jdbc.update("""
                INSERT INTO member_memberships (organisation_id, gym_id, member_id, membership_plan_id, start_date,
                    end_date, next_billing_date, monthly_amount, billing_cycle, status, auto_renew, class_credits_remaining)
                VALUES (?, ?, ?, ?, ?, ?, ?, 50, 'monthly', 'ACTIVE', ?, 1)
                """, orgId, gymId, memberId, planId, endDate.minusMonths(1), endDate, endDate, autoRenew);
    }

    private String membershipStatus() {
        return jdbc.queryForObject("SELECT status FROM member_memberships WHERE member_id = ?", String.class, memberId);
    }

    private Integer credits() {
        return jdbc.queryForObject("SELECT class_credits_remaining FROM member_memberships WHERE member_id = ?",
                Integer.class, memberId);
    }
}
