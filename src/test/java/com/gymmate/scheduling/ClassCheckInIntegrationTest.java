package com.gymmate.scheduling;

import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.port.UserRepository;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.scheduling.internal.application.ClassAttendanceService;
import com.gymmate.support.PostgresIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Members check in by scanning the session's code; who came is settled once it is over. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@DisplayName("Class check-in")
class ClassCheckInIntegrationTest extends PostgresIntegrationTest {

  @Autowired MockMvc mockMvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired UserRepository userRepository;
  @Autowired JwtService jwtService;
  @Autowired ClassAttendanceService attendanceService;

  private final LocalDateTime now = LocalDateTime.now(ZoneId.of("Africa/Lagos"));

  UUID orgId;
  UUID gymId;
  UUID memberId;
  String member;
  String desk;

  @BeforeEach
  void seed() {
    orgId = organisation();
    gymId = gym(orgId);
    User user = user(orgId, "MEMBER", "Ada", "Obi");
    memberId = memberOf(user, orgId, gymId);
    member = bearer(user);
    desk = bearer(user(orgId, "STAFF", "Desk", "D"));
  }

  @Test
  @DisplayName("a booked member scans the code and is checked in, once")
  void scan() throws Exception {
    UUID session = session(gymId, null, now.plusMinutes(10));
    UUID booking = book(session, memberId);

    checkIn(session, code(session), member).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.id").value(booking.toString()))
        .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
        .andExpect(jsonPath("$.data.checkedInAt").isNotEmpty());
    LocalDateTime first = checkedInAt(booking);
    assertThat(first).as("the gym's time, not the server's").isCloseTo(now, within(2, java.time.temporal.ChronoUnit.MINUTES));

    checkIn(session, code(session), member).andExpect(status().isOk());
    assertThat(checkedInAt(booking)).isEqualTo(first);
  }

  @Test
  @DisplayName("codes come 15 minutes at a time and are never cached")
  void batch() throws Exception {
    UUID session = session(gymId, null, now.plusMinutes(10));
    codes(session, desk).andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.data.codes.length()").value(30))
        .andExpect(jsonPath("$.data.secondsPerCode").value(30));
  }

  @Test
  @DisplayName("a code from later on, from another session, or made up is refused")
  void wrongCodes() throws Exception {
    UUID session = session(gymId, null, now.plusMinutes(10));
    UUID other = session(gymId, null, now.plusMinutes(10));
    book(session, memberId);
    List<String> batch = JsonPath.read(codes(session, desk).andReturn().getResponse().getContentAsString(), "$.data.codes");

    for (String code : new String[] {batch.get(5), code(other), "nonsense"}) {
      checkIn(session, code, member).andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.message").value("This code has expired. Scan the one on the screen now"));
    }
    checkIn(session, "", member).andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName("only someone with a live booking can check in")
  void needsABooking() throws Exception {
    UUID session = session(gymId, null, now.plusMinutes(10));
    String refusal = "You haven't booked this class. Ask the front desk to add you";
    checkIn(session, code(session), member).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(refusal));

    jdbc.update("UPDATE class_bookings SET status = 'CANCELLED' WHERE id = ?", book(session, memberId));
    checkIn(session, code(session), member).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(refusal));

    book(session, memberId); // booked again, with a cancelled one behind it
    checkIn(session, code(session), member).andExpect(status().isOk());
  }

  @Test
  @DisplayName("check-in opens 30 minutes before the class and closes when it ends")
  void window() throws Exception {
    codes(session(gymId, null, now.plusMinutes(40)), desk).andExpect(status().isBadRequest());
    codes(session(gymId, null, now.plusMinutes(29)), desk).andExpect(status().isOk());
    codes(session(gymId, null, now.minusMinutes(40)), desk).andExpect(status().isOk());
    codes(session(gymId, null, now.minusMinutes(50)), desk).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("This class is over"));
    UUID cancelled = session(gymId, null, now.plusMinutes(10));
    jdbc.update("UPDATE class_schedules SET status = 'CANCELLED' WHERE id = ?", cancelled);
    codes(cancelled, desk).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("This class was cancelled"));

    LocalDateTime start = now.plusDays(1).withHour(18).withMinute(0).withSecond(0).withNano(0);
    mockMvc.perform(get("/api/class-schedules/" + session(gymId, null, start)).header("Authorization", member))
        .andExpect(jsonPath("$.data.checkInOpensAt").value(org.hamcrest.Matchers.startsWith(start.toLocalDate() + "T17:30")));
  }

  @Test
  @DisplayName("a member books at another gym of the organisation and checks in there")
  void anotherGym() throws Exception {
    UUID session = session(gym(orgId), null, now.plusMinutes(10));
    book(session, memberId);
    checkIn(session, code(session), member).andExpect(status().isOk());
  }

  @Test
  @DisplayName("the codes are for the desk and the session's own trainer")
  void whoSeesTheCodes() throws Exception {
    User teacher = user(orgId, "TRAINER", "Tee", "T");
    UUID session = session(gymId, trainer(teacher), now.plusMinutes(10));
    UUID booking = book(session, memberId);
    User otherTrainer = user(orgId, "TRAINER", "Oth", "Er");
    trainer(otherTrainer);

    codes(session, bearer(teacher)).andExpect(status().isOk());
    codes(session, bearer(otherTrainer)).andExpect(status().isForbidden());
    codes(session, member).andExpect(status().isForbidden());
    checkIn(session, code(session), desk).andExpect(status().isForbidden());
    noShow(booking, bearer(otherTrainer)).andExpect(status().isForbidden());
    noShow(booking, member).andExpect(status().isForbidden());

    UUID strangers = organisation();
    UUID strangersGym = gym(strangers);
    User outsider = user(strangers, "MEMBER", "X", "Y");
    memberOf(outsider, strangers, strangersGym);
    codes(session, "Bearer " + jwtService.generateToken(user(strangers, "GYM_OWNER", "X", "Z"), strangersGym))
        .andExpect(status().isNotFound());
    checkIn(session, code(session), "Bearer " + jwtService.generateToken(outsider, strangersGym)).andExpect(status().isNotFound());
  }

  @Test
  @DisplayName("staff mark who didn't come once it has started, and can undo it")
  void noShowByHand() throws Exception {
    noShow(book(session(gymId, null, now.plusMinutes(10)), memberId), desk).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("This class hasn't started yet"));

    UUID booking = book(session(gymId, null, now.minusMinutes(10)), memberId);
    noShow(booking, desk).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("NO_SHOW"));
    checkInByHand(booking).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CONFIRMED"));
    noShow(booking, desk).andExpect(status().isOk()).andExpect(jsonPath("$.data.checkedInAt").isEmpty());

    UUID over = book(session(gymId, null, now.minusDays(2)), memberId);
    checkInByHand(over).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("COMPLETED"));
  }

  @Test
  @DisplayName("an hour after a class, whoever was checked in attended and the rest didn't come")
  void settles() {
    UUID session = session(gymId, null, now.minusHours(2));
    UUID came = checkedIn(book(session, memberId));
    UUID missed = book(session, anotherMember());
    UUID cancelled = book(session, anotherMember());
    jdbc.update("UPDATE class_bookings SET status = 'CANCELLED' WHERE id = ?", cancelled);

    attendanceService.closeFinishedSessions();

    assertThat(statusOf(came)).isEqualTo("COMPLETED");
    assertThat(statusOf(missed)).isEqualTo("NO_SHOW");
    assertThat(statusOf(cancelled)).isEqualTo("CANCELLED");
  }

  @Test
  @DisplayName("classes nobody took attendance for, just over, long over or cancelled are left alone")
  void leavesAlone() {
    UUID noAttendance = book(session(gymId, null, now.minusHours(2)), memberId);
    UUID justOver = checkedIn(book(session(gymId, null, now.minusMinutes(60)), memberId));
    UUID longOver = checkedIn(book(session(gymId, null, now.minusDays(2)), memberId));
    UUID cancelledSession = session(gymId, null, now.minusHours(2));
    UUID ofCancelled = checkedIn(book(cancelledSession, memberId));
    jdbc.update("UPDATE class_schedules SET status = 'CANCELLED' WHERE id = ?", cancelledSession);

    attendanceService.closeFinishedSessions();

    for (UUID booking : new UUID[] {noAttendance, justOver, longOver, ofCancelled}) {
      assertThat(statusOf(booking)).isEqualTo("CONFIRMED");
    }
  }

  // ---- helpers ----

  private ResultActions codes(UUID session, String bearer) throws Exception {
    return mockMvc.perform(get("/api/class-schedules/" + session + "/check-in-codes").header("Authorization", bearer));
  }

  private String code(UUID session) throws Exception {
    return JsonPath.read(codes(session, desk).andReturn().getResponse().getContentAsString(), "$.data.codes[0]");
  }

  private ResultActions checkIn(UUID session, String code, String bearer) throws Exception {
    return mockMvc.perform(post("/api/bookings/check-in").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
        .content("{\"scheduleId\":\"%s\",\"code\":\"%s\"}".formatted(session, code)));
  }

  private ResultActions checkInByHand(UUID booking) throws Exception {
    return mockMvc.perform(put("/api/bookings/" + booking + "/check-in").header("Authorization", desk));
  }

  private ResultActions noShow(UUID booking, String bearer) throws Exception {
    return mockMvc.perform(put("/api/bookings/" + booking + "/no-show").header("Authorization", bearer));
  }

  private String statusOf(UUID booking) {
    return jdbc.queryForObject("SELECT status FROM class_bookings WHERE id = ?", String.class, booking);
  }

  private LocalDateTime checkedInAt(UUID booking) {
    return jdbc.queryForObject("SELECT checked_in_at FROM class_bookings WHERE id = ?", LocalDateTime.class, booking);
  }

  private UUID checkedIn(UUID booking) {
    jdbc.update("UPDATE class_bookings SET checked_in_at = now() WHERE id = ?", booking);
    return booking;
  }

  private UUID anotherMember() {
    return memberOf(user(orgId, "MEMBER", "Bo", "B"), orgId, gymId);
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

  private User user(UUID organisation, String role, String first, String last) {
    UUID id = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified)
        VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', true)
        """, id, organisation, "user-" + id + "@test.local", first, last, role);
    return userRepository.findById(id).orElseThrow();
  }

  private UUID memberOf(User user, UUID organisation, UUID gym) {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO members (id, organisation_id, gym_id, user_id) VALUES (?, ?, ?, ?)", id, organisation, gym, user.getId());
    return id;
  }

  private UUID trainer(User user) {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO trainers (id, organisation_id, user_id) VALUES (?, ?, ?)", id, orgId, user.getId());
    return id;
  }

  /** A 45 minute class. */
  private UUID session(UUID gym, UUID trainer, LocalDateTime start) {
    UUID classId = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO classes (id, organisation_id, gym_id, name, duration_minutes, capacity) VALUES (?, ?, ?, 'Spin', 45, 10)",
        classId, orgId, gym);
    jdbc.update("""
        INSERT INTO class_schedules (id, organisation_id, gym_id, class_id, trainer_id, start_time, end_time)
        VALUES (?, ?, ?, ?, ?, ?, ?)
        """, id, orgId, gym, classId, trainer, start, start.plusMinutes(45));
    return id;
  }

  private UUID book(UUID session, UUID member) {
    UUID id = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO class_bookings (id, organisation_id, gym_id, member_id, class_schedule_id, status)
        VALUES (?, ?, ?, ?, ?, 'CONFIRMED')
        """, id, orgId, gymId, member, session);
    return id;
  }
}
