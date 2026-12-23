package com.gymmate.scheduling;

import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.port.UserRepository;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.scheduling.api.ClassesFacade;
import com.gymmate.scheduling.internal.application.ClassScheduleService;
import com.gymmate.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A gym's sessions are the ones stored with its gym id, whatever category their class has. Classes made on the
 * dashboard can point at a category that doesn't exist, and those sessions used to never show.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@DisplayName("A gym's class sessions")
class ScheduleGymListingIntegrationTest extends PostgresIntegrationTest {

  @Autowired MockMvc mockMvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;
  @Autowired UserRepository userRepository;
  @Autowired JwtService jwtService;
  @Autowired ClassScheduleService scheduleService;
  @Autowired ClassesFacade classesFacade;

  UUID orgId;
  UUID gymId;
  UUID otherGymId;
  UUID spinClass;     // its category belongs to the gym: the only kind that used to show
  UUID yogaClass;     // its category doesn't exist, as on production
  UUID hiitClass;     // no category
  UUID liftingClass;  // a category from the other gym
  UUID tomorrow8;
  List<UUID> gymSessions;
  UUID otherGymSession;

  @BeforeEach
  void seed() {
    orgId = UUID.randomUUID();
    gymId = UUID.randomUUID();
    otherGymId = UUID.randomUUID();
    jdbc.update("INSERT INTO organisations (id, name, slug) VALUES (?, 'Acme', ?)", orgId, "org-" + orgId);
    jdbc.update("""
        INSERT INTO subscriptions (organisation_id, tier_id, status, current_period_start, current_period_end)
        SELECT ?, id, 'ACTIVE', now(), now() + interval '30 days' FROM subscription_tiers WHERE name = 'starter'
        """, orgId);
    jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug) VALUES (?, ?, 'Acme Lekki', ?)",
        gymId, orgId, "gym-" + gymId);
    jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug) VALUES (?, ?, 'Acme Ikeja', ?)",
        otherGymId, orgId, "gym-" + otherGymId);
    UUID ownCategory = category(gymId);
    UUID otherCategory = category(otherGymId);

    spinClass = gymClass(gymId, ownCategory, "Spin");
    yogaClass = gymClass(gymId, UUID.randomUUID(), "Yoga");
    hiitClass = gymClass(gymId, null, "HIIT");
    liftingClass = gymClass(gymId, otherCategory, "Lifting");
    UUID otherGymClass = gymClass(otherGymId, ownCategory, "Boxing");

    LocalDateTime day = LocalDate.now().plusDays(1).atStartOfDay();
    tomorrow8 = session(gymId, yogaClass, day.plusHours(8));
    gymSessions = List.of(tomorrow8, session(gymId, hiitClass, day.plusHours(10)),
        session(gymId, spinClass, day.plusHours(12)), session(gymId, liftingClass, day.plusHours(18)));
    // Its class's category is the first gym's: the old query listed it there.
    otherGymSession = session(otherGymId, otherGymClass, day.plusHours(9));
  }

  @Test
  @DisplayName("lists every session stored with the gym, oldest first, and no other gym's")
  void listsTheGymsSessions() throws Exception {
    mockMvc.perform(get("/api/class-schedules/gym/" + gymId).header("Authorization", bearer("GYM_OWNER")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data[*].id", contains(gymSessions.stream().map(UUID::toString).toArray())))
        .andExpect(jsonPath("$.data[*].id", not(hasItem(otherGymSession.toString()))));
  }

  @Test
  @DisplayName("a session scheduled on the dashboard for a class whose category doesn't exist shows up")
  void scheduledFromTheDashboard() throws Exception {
    String start = LocalDate.now().plusDays(2).atTime(12, 0).toString();
    String end = LocalDate.now().plusDays(2).atTime(13, 0).toString();
    String body = mockMvc.perform(post("/api/class-schedules").header("Authorization", bearer("GYM_OWNER"))
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"gymId":"%s","classId":"%s","startTime":"%s","endTime":"%s"}""".formatted(gymId, yogaClass, start, end)))
        .andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString();
    String id = com.jayway.jsonpath.JsonPath.read(body, "$.data.id");

    mockMvc.perform(get("/api/class-schedules/gym/" + gymId).header("Authorization", bearer("MEMBER")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data[*].id", hasItem(id)));
  }

  @Test
  @DisplayName("the other gym-based lookups find the same sessions")
  void otherLookups() {
    LocalDateTime from = LocalDateTime.now();
    LocalDateTime to = LocalDate.now().plusDays(2).atStartOfDay();

    assertThat(scheduleService.findAvailable(gymId, from, to)).extracting(s -> s.getId())
        .containsExactlyElementsOf(gymSessions);
    assertThat(classesFacade.countByGymIdAndStartTimeBetween(gymId, from, to)).isEqualTo(4);
  }

  @Test
  @DisplayName("booking reports count bookings of every class, by class, hour and day")
  void bookingReports() {
    User memberUser = seedUser("MEMBER");
    UUID memberId = UUID.randomUUID();
    jdbc.update("INSERT INTO members (id, organisation_id, gym_id, user_id) VALUES (?, ?, ?, ?)",
        memberId, orgId, gymId, memberUser.getId());
    jdbc.update("""
        INSERT INTO class_bookings (organisation_id, gym_id, member_id, class_schedule_id, status)
        VALUES (?, ?, ?, ?, 'CONFIRMED')
        """, orgId, gymId, memberId, tomorrow8);
    LocalDateTime from = LocalDateTime.now().minusDays(1);
    LocalDateTime to = LocalDateTime.now().plusDays(1);

    assertThat(classesFacade.countBookingsByClassForGym(gymId, from, to))
        .singleElement().satisfies(row -> assertThat(row).containsExactly("Yoga", 1L));
    // The session starts at 08:00.
    assertThat(classesFacade.countBookingsByTimeSlot(gymId, from, to)).singleElement()
        .satisfies(row -> assertThat(List.of(((Number) row[0]).intValue(), ((Number) row[1]).longValue()))
            .containsExactly(8, 1L));
    // Booked today; the report counts Sunday as 1.
    int today = LocalDate.now().getDayOfWeek().getValue() % 7 + 1;
    assertThat(classesFacade.countBookingsByDayOfWeek(gymId, from, to)).singleElement()
        .satisfies(row -> assertThat(List.of(((Number) row[0]).intValue(), ((Number) row[1]).longValue()))
            .containsExactly(today, 1L));
  }

  @Test
  @DisplayName("V30 fills in a missing gym id from the class's category, or else the class")
  void backfill() {
    LocalDateTime day = LocalDate.now().plusDays(3).atStartOfDay();
    UUID viaCategory = session(null, spinClass, day.plusHours(8));
    UUID viaClass = session(null, hiitClass, day.plusHours(9));

    new ResourceDatabasePopulator(new ClassPathResource("db/migration/V30__Backfill_Class_Schedule_Gym.sql"))
        .execute(dataSource);

    assertThat(gymOf(viaCategory)).isEqualTo(gymId);
    assertThat(gymOf(viaClass)).isEqualTo(gymId);
  }

  private UUID category(UUID gym) {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO class_categories (id, organisation_id, gym_id, name) VALUES (?, ?, ?, 'Cardio')",
        id, orgId, gym);
    return id;
  }

  private UUID gymClass(UUID gym, UUID categoryId, String name) {
    UUID id = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO classes (id, organisation_id, gym_id, category_id, name, duration_minutes)
        VALUES (?, ?, ?, ?, ?, 60)
        """, id, orgId, gym, categoryId, name);
    return id;
  }

  private UUID session(UUID gym, UUID classId, LocalDateTime start) {
    UUID id = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO class_schedules (id, organisation_id, gym_id, class_id, start_time, end_time)
        VALUES (?, ?, ?, ?, ?, ?)
        """, id, orgId, gym, classId, start, start.plusHours(1));
    return id;
  }

  private UUID gymOf(UUID scheduleId) {
    return jdbc.queryForObject("SELECT gym_id FROM class_schedules WHERE id = ?", UUID.class, scheduleId);
  }

  private String bearer(String role) {
    return "Bearer " + jwtService.generateToken(seedUser(role), gymId);
  }

  private User seedUser(String role) {
    UUID id = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified)
        VALUES (?, ?, ?, 'Test', 'User', ?, 'ACTIVE', true)
        """, id, orgId, id + "@test.local", role);
    return userRepository.findById(id).orElseThrow();
  }
}
