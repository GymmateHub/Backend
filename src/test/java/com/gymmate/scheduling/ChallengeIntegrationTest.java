package com.gymmate.scheduling;

import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.port.UserRepository;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.support.PostgresIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A gym sets a challenge, members join it, and the classes they are checked in to count towards it. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@DisplayName("Challenges")
class ChallengeIntegrationTest extends PostgresIntegrationTest {

  @Autowired MockMvc mockMvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired UserRepository userRepository;
  @Autowired JwtService jwtService;

  private final LocalDate today = LocalDate.now(ZoneId.of("Africa/Lagos"));
  private final LocalDate start = today.minusDays(10);
  private final LocalDate end = today.plusDays(10);

  UUID orgId;
  UUID gymId;
  UUID otherGymId;
  UUID memberId;
  String member;
  String owner;

  @BeforeEach
  void seed() {
    orgId = organisation();
    gymId = gym(orgId);
    otherGymId = gym(orgId);
    User user = user(orgId, "MEMBER");
    memberId = memberOf(user);
    member = bearer(user);
    owner = bearer(user(orgId, "GYM_OWNER"));
  }

  @Test
  @DisplayName("a member joins and each class they are checked in to counts, until it is complete")
  void joinsAndCompletes() throws Exception {
    String id = create(2);
    call(GET, "/gym/" + gymId, member).andExpect(status().isOk())
        .andExpect(jsonPath("$.data[0].id").value(id))
        .andExpect(jsonPath("$.data[0].status").value("ACTIVE"))
        .andExpect(jsonPath("$.data[0].participantCount").value(0))
        .andExpect(jsonPath("$.data[0].myProgress").value(nullValue()));

    call(POST, "/" + id + "/join", member).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.participantCount").value(1))
        .andExpect(jsonPath("$.data.myProgress.classesAttended").value(0))
        .andExpect(jsonPath("$.data.myProgress.completed").value(false));

    attend(memberId, gymId, today.minusDays(1).atTime(18, 0));
    call(GET, "/" + id, member).andExpect(jsonPath("$.data.myProgress.classesAttended").value(1))
        .andExpect(jsonPath("$.data.myProgress.completed").value(false));

    attend(memberId, gymId, today.atTime(7, 0));
    call(GET, "/mine", member).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.length()").value(1))
        .andExpect(jsonPath("$.data[0].id").value(id))
        .andExpect(jsonPath("$.data[0].targetClasses").value(2))
        .andExpect(jsonPath("$.data[0].myProgress.classesAttended").value(2))
        .andExpect(jsonPath("$.data[0].myProgress.completed").value(true));
  }

  @Test
  @DisplayName("only attended classes of the gym, within the dates, count")
  void whatCounts() throws Exception {
    String id = create(5);
    call(POST, "/" + id + "/join", member);

    attend(memberId, gymId, start.atStartOfDay());          // first minute
    attend(memberId, gymId, end.atTime(23, 59));            // last minute
    UUID completed = attend(memberId, gymId, today.atTime(9, 0));
    jdbc.update("UPDATE class_bookings SET status = 'COMPLETED' WHERE id = ?", completed);
    // Booked at the desk of the other gym: the booking has that gym, the class doesn't.
    UUID bookedElsewhere = attend(memberId, gymId, today.atTime(11, 0));
    jdbc.update("UPDATE class_bookings SET gym_id = ? WHERE id = ?", otherGymId, bookedElsewhere);

    attend(memberId, gymId, start.minusDays(1).atTime(23, 59));
    attend(memberId, gymId, end.plusDays(1).atStartOfDay());
    attend(memberId, otherGymId, today.atTime(10, 0));
    attend(memberOf(user(orgId, "MEMBER")), gymId, today.atTime(12, 0));
    UUID notCheckedIn = attend(memberId, gymId, today.atTime(13, 0));
    jdbc.update("UPDATE class_bookings SET checked_in_at = NULL WHERE id = ?", notCheckedIn);
    UUID cancelled = attend(memberId, gymId, today.atTime(14, 0));
    jdbc.update("UPDATE class_bookings SET status = 'CANCELLED' WHERE id = ?", cancelled);
    UUID noShow = attend(memberId, gymId, today.atTime(15, 0));
    jdbc.update("UPDATE class_bookings SET status = 'NO_SHOW' WHERE id = ?", noShow);

    call(GET, "/" + id, member).andExpect(jsonPath("$.data.myProgress.classesAttended").value(4));
  }

  @Test
  @DisplayName("joining twice counts once, and leaving can be undone by joining again")
  void joinTwiceAndLeave() throws Exception {
    String id = create(3);
    call(POST, "/" + id + "/join", member).andExpect(status().isOk());
    call(POST, "/" + id + "/join", member).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.participantCount").value(1));

    call(DELETE, "/" + id + "/join", member).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.participantCount").value(0))
        .andExpect(jsonPath("$.data.myProgress").value(nullValue()));
    call(DELETE, "/" + id + "/join", member).andExpect(status().isOk());
    call(GET, "/mine", member).andExpect(jsonPath("$.data").isEmpty());

    call(POST, "/" + id + "/join", member).andExpect(jsonPath("$.data.participantCount").value(1));
  }

  @Test
  @DisplayName("one that hasn't started can be joined; one that has ended can't")
  void joinByDate() throws Exception {
    String upcoming = createdId(send(POST, "/gym/" + gymId, owner, body(3, today.plusDays(2), today.plusDays(9))));
    call(POST, "/" + upcoming + "/join", member).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.status").value("UPCOMING"));

    String ended = create(3);
    send(PUT, "/" + ended, owner, body(3, start, today.minusDays(1))).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.status").value("ENDED"));
    call(POST, "/" + ended + "/join", member).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("This challenge has ended"));
  }

  @Test
  @DisplayName("staff see everyone's progress, most classes first; members don't")
  void participants() throws Exception {
    String id = create(1);
    User other = user(orgId, "MEMBER");
    UUID otherMemberId = memberOf(other);
    call(POST, "/" + id + "/join", member);
    call(POST, "/" + id + "/join", bearer(other));
    attend(otherMemberId, gymId, today.atTime(8, 0));

    call(GET, "/" + id + "/participants", bearer(user(orgId, "STAFF"))).andExpect(status().isOk())
        .andExpect(jsonPath("$.data[*].memberId", contains(otherMemberId.toString(), memberId.toString())))
        .andExpect(jsonPath("$.data[*].classesAttended", contains(1, 0)))
        .andExpect(jsonPath("$.data[*].completed", contains(true, false)));
    call(GET, "/" + id + "/participants", member).andExpect(status().isForbidden());
  }

  @Test
  @DisplayName("editing the target changes who has completed it, and deleting removes it but no booking")
  void editAndDelete() throws Exception {
    String id = create(2);
    call(POST, "/" + id + "/join", member);
    UUID booking = attend(memberId, gymId, today.atTime(8, 0));

    send(PUT, "/" + id, owner, body(1, start, end)).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.targetClasses").value(1))
        .andExpect(jsonPath("$.data.participantCount").value(1));
    call(GET, "/" + id, member).andExpect(jsonPath("$.data.myProgress.completed").value(true));

    call(DELETE, "/" + id, owner).andExpect(status().isOk());
    call(GET, "/" + id, member).andExpect(status().isNotFound());
    call(GET, "/mine", member).andExpect(jsonPath("$.data").isEmpty());
    assertThat(jdbc.queryForObject("SELECT count(*) FROM class_bookings WHERE id = ?", Integer.class, booking)).isEqualTo(1);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(delimiter = '|', value = {
      "no title       | {\"targetClasses\":3,\"startDate\":\"2099-01-01\",\"endDate\":\"2099-02-01\"}",
      "no target      | {\"title\":\"T\",\"startDate\":\"2099-01-01\",\"endDate\":\"2099-02-01\"}",
      "target of none | {\"title\":\"T\",\"targetClasses\":0,\"startDate\":\"2099-01-01\",\"endDate\":\"2099-02-01\"}",
      "minus points   | {\"title\":\"T\",\"targetClasses\":3,\"startDate\":\"2099-01-01\",\"endDate\":\"2099-02-01\",\"points\":-1}",
      "ends first     | {\"title\":\"T\",\"targetClasses\":3,\"startDate\":\"2099-02-01\",\"endDate\":\"2099-01-01\"}",
      "already over   | {\"title\":\"T\",\"targetClasses\":3,\"startDate\":\"2020-01-01\",\"endDate\":\"2020-02-01\"}"})
  @DisplayName("isn't created with")
  void refusesBadDetails(String kind, String json) throws Exception {
    send(POST, "/gym/" + gymId, owner, json).andExpect(status().isBadRequest());
    assertThat(jdbc.queryForObject("SELECT count(*) FROM challenges WHERE gym_id = ?", Integer.class, gymId)).isZero();
  }

  @Test
  @DisplayName("members and front-desk staff can't create, edit or delete them")
  void managingNeedsPermission() throws Exception {
    String id = create(3);
    for (String caller : new String[] {member, bearer(user(orgId, "STAFF"))}) {
      send(POST, "/gym/" + gymId, caller, body(3, start, end)).andExpect(status().isForbidden());
      send(PUT, "/" + id, caller, body(9, start, end)).andExpect(status().isForbidden());
      call(DELETE, "/" + id, caller).andExpect(status().isForbidden());
    }
    call(POST, "/" + id + "/join", owner).andExpect(status().isForbidden());
  }

  @Test
  @DisplayName("another organisation can't see, join or change them")
  void otherOrganisation() throws Exception {
    String id = create(3);
    UUID stranger = organisation();
    gym(stranger);
    User strangerMember = user(stranger, "MEMBER");
    UUID strangerGym = jdbc.queryForObject("SELECT id FROM gyms WHERE organisation_id = ?", UUID.class, stranger);
    jdbc.update("INSERT INTO members (id, organisation_id, gym_id, user_id) VALUES (?, ?, ?, ?)",
        UUID.randomUUID(), stranger, strangerGym, strangerMember.getId());
    String outsider = "Bearer " + jwtService.generateToken(strangerMember, strangerGym);
    String outsideOwner = "Bearer " + jwtService.generateToken(user(stranger, "GYM_OWNER"), strangerGym);

    call(GET, "/gym/" + gymId, outsider).andExpect(status().isNotFound());
    call(GET, "/" + id, outsider).andExpect(status().isNotFound());
    call(POST, "/" + id + "/join", outsider).andExpect(status().isNotFound());
    send(POST, "/gym/" + gymId, outsideOwner, body(3, start, end)).andExpect(status().isNotFound());
    send(PUT, "/" + id, outsideOwner, body(9, start, end)).andExpect(status().isNotFound());
    call(GET, "/" + id + "/participants", outsideOwner).andExpect(status().isNotFound());
    call(DELETE, "/" + id, outsideOwner).andExpect(status().isNotFound());
    call(GET, "/" + id, member).andExpect(status().isOk());
  }

  @Test
  @DisplayName("a member can join one at another gym of the organisation than the one in their token")
  void anotherGymOfTheOrganisation() throws Exception {
    String id = createdId(send(POST, "/gym/" + otherGymId, owner, body(1, start, end)));
    call(POST, "/" + id + "/join", member).andExpect(status().isOk());
    attend(memberId, otherGymId, today.atTime(8, 0));

    call(GET, "/gym/" + otherGymId, member)
        .andExpect(jsonPath("$.data[0].myProgress.completed").value(true));
    call(GET, "/mine", member).andExpect(jsonPath("$.data[0].myProgress.classesAttended").value(1));
  }

  // ---- helpers ----

  private String create(int target) throws Exception {
    return createdId(send(POST, "/gym/" + gymId, owner, body(target, start, end)));
  }

  private static String createdId(ResultActions created) throws Exception {
    return JsonPath.read(created.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.data.id");
  }

  private static String body(int target, LocalDate start, LocalDate end) {
    return """
        {"title":"December streak","description":"Keep going","category":"Consistency","targetClasses":%d,
         "startDate":"%s","endDate":"%s","points":100}""".formatted(target, start, end);
  }

  private ResultActions call(HttpMethod method, String path, String bearer) throws Exception {
    return mockMvc.perform(request(method, "/api/challenges" + path).header("Authorization", bearer));
  }

  private ResultActions send(HttpMethod method, String path, String bearer, String json) throws Exception {
    return mockMvc.perform(request(method, "/api/challenges" + path).header("Authorization", bearer)
        .contentType(MediaType.APPLICATION_JSON).content(json));
  }

  private String bearer(User user) {
    return "Bearer " + jwtService.generateToken(user, gymId);
  }

  private UUID organisation() {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO organisations (id, name, slug) VALUES (?, 'Acme', ?)", id, "org-" + id);
    jdbc.update("""
        INSERT INTO subscriptions (organisation_id, tier_id, status, current_period_start, current_period_end)
        SELECT ?, id, 'ACTIVE', now(), now() + interval '30 days' FROM subscription_tiers WHERE name = 'starter'
        """, id);
    return id;
  }

  private UUID gym(UUID organisation) {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug, timezone) VALUES (?, ?, 'Acme Gym', ?, 'Africa/Lagos')",
        id, organisation, "gym-" + id);
    return id;
  }

  private User user(UUID organisation, String role) {
    UUID id = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified)
        VALUES (?, ?, ?, 'Mo', 'User', ?, 'ACTIVE', true)
        """, id, organisation, "user-" + id + "@test.local", role);
    return userRepository.findById(id).orElseThrow();
  }

  private UUID memberOf(User user) {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO members (id, organisation_id, gym_id, user_id) VALUES (?, ?, ?, ?)", id, orgId, gymId, user.getId());
    return id;
  }

  /** A booking the front desk has checked in, for a new session at that time. */
  private UUID attend(UUID member, UUID gym, LocalDateTime at) {
    UUID classId = UUID.randomUUID();
    UUID scheduleId = UUID.randomUUID();
    UUID bookingId = UUID.randomUUID();
    jdbc.update("INSERT INTO classes (id, organisation_id, gym_id, name, duration_minutes, capacity) VALUES (?, ?, ?, 'Spin', 45, 10)",
        classId, orgId, gym);
    jdbc.update("INSERT INTO class_schedules (id, organisation_id, gym_id, class_id, start_time, end_time) VALUES (?, ?, ?, ?, ?, ?)",
        scheduleId, orgId, gym, classId, at, at.plusMinutes(45));
    jdbc.update("""
        INSERT INTO class_bookings (id, organisation_id, gym_id, member_id, class_schedule_id, status, checked_in_at)
        VALUES (?, ?, ?, ?, ?, 'CONFIRMED', ?)
        """, bookingId, orgId, gym, member, scheduleId, at);
    return bookingId;
  }
}
