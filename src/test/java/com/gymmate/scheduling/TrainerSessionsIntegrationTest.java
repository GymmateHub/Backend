package com.gymmate.scheduling;

import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.port.UserRepository;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.PATCH;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Managers give sessions to trainers; trainers take free ones, hand them back and run their own. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@DisplayName("A trainer's sessions")
class TrainerSessionsIntegrationTest extends PostgresIntegrationTest {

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

  private final LocalDate inThreeDays = LocalDate.now(ZoneId.of("Africa/Lagos")).plusDays(3);

  UUID orgId;
  UUID gymId;
  UUID otherGymId;
  UUID ada;
  String adaToken;
  UUID bayo;
  String bayoToken;
  String manager;
  UUID evening;

  @BeforeEach
  void seed() {
    orgId = organisation();
    gymId = gym(orgId);
    otherGymId = gym(orgId);
    User adaUser = user(orgId, "TRAINER");
    ada = trainer(orgId, adaUser);
    adaToken = bearer(adaUser);
    User bayoUser = user(orgId, "TRAINER");
    bayo = trainer(orgId, bayoUser);
    bayoToken = bearer(bayoUser);
    manager = bearer(user(orgId, "MANAGER"));
    evening = session(gymId, null, inThreeDays.atTime(18, 0));
  }

  // ---- taking and handing back ----

  @Test
  @DisplayName("a trainer takes a free session; it is then theirs and nobody else can take it")
  void claims() throws Exception {
    call(POST, evening + "/claim", adaToken).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.trainerId").value(ada.toString()));
    call(POST, evening + "/claim", adaToken).andExpect(status().isOk()); // a retry changes nothing

    call(POST, evening + "/claim", bayoToken).andExpect(status().isConflict())
        .andExpect(jsonPath("$.message").value("Another trainer already has this class"));

    call(GET, "mine", adaToken).andExpect(status().isOk())
        .andExpect(jsonPath("$.data[*].id", contains(evening.toString())))
        .andExpect(jsonPath("$.data[0].gymId").value(gymId.toString()));
    call(GET, "mine", bayoToken).andExpect(jsonPath("$.data").isEmpty());
  }

  @Test
  @DisplayName("when several trainers ask at once, exactly one gets it")
  void claimedAtOnce() throws Exception {
    List<Callable<Integer>> asks = List.of(adaToken, bayoToken).stream()
        .<Callable<Integer>>map(t -> () -> call(POST, evening + "/claim", t).andReturn().getResponse().getStatus()).toList();
    assertThat(together(asks)).containsExactlyInAnyOrder(200, 409);
    assertThat(trainerOf(evening)).isIn(ada, bayo);
  }

  @Test
  @DisplayName("a trainer asking for two overlapping sessions at once gets one")
  void overlappingClaimsAtOnce() throws Exception {
    UUID sameTime = session(otherGymId, null, inThreeDays.atTime(18, 15));
    List<Callable<Integer>> asks = List.of(evening, sameTime).stream()
        .<Callable<Integer>>map(id -> () -> call(POST, id + "/claim", adaToken).andReturn().getResponse().getStatus()).toList();
    assertThat(together(asks)).containsExactlyInAnyOrder(200, 400);
  }

  @Test
  @DisplayName("a session that clashes with one of theirs, even at another gym, can't be taken; one straight after can")
  void clash() throws Exception {
    session(otherGymId, ada, inThreeDays.atTime(17, 45));
    call(POST, evening + "/claim", adaToken).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Trainer has another scheduled class in this time range"));

    UUID after = session(gymId, null, inThreeDays.atTime(18, 30));
    call(POST, after + "/claim", adaToken).andExpect(status().isOk());
  }

  @Test
  @DisplayName("they take and hand back sessions at the organisation's other gyms too")
  void atAnotherGym() throws Exception {
    UUID there = session(otherGymId, null, inThreeDays.atTime(10, 0));
    call(POST, there + "/claim", adaToken).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.trainerId").value(ada.toString()));
    call(GET, "mine", adaToken).andExpect(jsonPath("$.data[0].id").value(there.toString()));
    call(DELETE, there + "/claim", adaToken).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.trainerId").value(nullValue()));
  }

  @Test
  @DisplayName("another gym's timetable, classes and bookings work without signing in to it")
  void timetableOfAnotherGym() throws Exception {
    UUID there = session(otherGymId, ada, inThreeDays.atTime(10, 0));
    UUID member = member();
    for (String caller : List.of(manager, adaToken)) {
      call(GET, "gym/" + otherGymId, caller).andExpect(jsonPath("$.data[*].id", contains(there.toString())));
      send(GET, "/api/classes/gym/" + otherGymId, caller, "").andExpect(jsonPath("$.data.length()").value(1));
    }
    String body = send(POST, "/api/bookings", adaToken, bookingBody(there, member)).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString();
    send(POST, "/api/bookings", adaToken, bookingBody(there, member)).andExpect(status().isBadRequest());
    jdbc.update("UPDATE class_bookings SET gym_id = ? WHERE class_schedule_id = ?", otherGymId, there);
    send(GET, "/api/bookings/schedule/" + there, adaToken, "").andExpect(jsonPath("$.data.length()").value(1));
    assertThat(jdbc.queryForObject("SELECT booked_count FROM class_schedules WHERE id = ?", Integer.class, there)).isEqualTo(1);
    send(PUT, "/api/bookings/" + com.jayway.jsonpath.JsonPath.read(body, "$.data.id") + "/cancel", adaToken, "").andExpect(status().isOk());
    assertThat(jdbc.queryForObject("SELECT booked_count FROM class_schedules WHERE id = ?", Integer.class, there)).isZero();
  }

  @Test
  @DisplayName("another organisation sees none of it")
  void otherOrganisationSeesNothing() throws Exception {
    booking(evening, member());
    UUID strangers = organisation();
    String outsider = "Bearer " + jwtService.generateToken(user(strangers, "GYM_OWNER"), gym(strangers));
    call(GET, "gym/" + gymId, outsider).andExpect(jsonPath("$.data").isEmpty());
    send(GET, "/api/classes/gym/" + gymId, outsider, "").andExpect(jsonPath("$.data").isEmpty());
    send(GET, "/api/bookings/schedule/" + evening, outsider, "").andExpect(jsonPath("$.data").isEmpty());
  }

  @Test
  @DisplayName("one that has started or is cancelled can't be taken")
  void notOpen() throws Exception {
    UUID past = session(gymId, null, inThreeDays.minusDays(5).atTime(18, 0));
    call(POST, past + "/claim", adaToken).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("This class has already started"));
    jdbc.update("UPDATE class_schedules SET status = 'CANCELLED' WHERE id = ?", evening);
    call(POST, evening + "/claim", adaToken).andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName("they hand it back until 24 hours before, and only their own")
  void handsBack() throws Exception {
    call(POST, evening + "/claim", adaToken);
    call(DELETE, evening + "/claim", bayoToken).andExpect(status().isBadRequest());
    call(DELETE, evening + "/claim", adaToken).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.trainerId").value(nullValue()));
    call(POST, evening + "/claim", bayoToken).andExpect(status().isOk());

    UUID soon = session(gymId, ada, LocalDateTime.now(ZoneId.of("Africa/Lagos")).plusHours(23));
    call(DELETE, soon + "/claim", adaToken).andExpect(status().isBadRequest());
    assertThat(trainerOf(soon)).isEqualTo(ada);
    UUID later = session(gymId, ada, LocalDateTime.now(ZoneId.of("Africa/Lagos")).plusHours(25));
    call(DELETE, later + "/claim", adaToken).andExpect(status().isOk());
  }

  @Test
  @DisplayName("only trainers take sessions, and only of their own organisation")
  void whoClaims() throws Exception {
    call(POST, evening + "/claim", manager).andExpect(status().isForbidden());
    call(POST, evening + "/claim", bearer(user(orgId, "MEMBER"))).andExpect(status().isForbidden());

    UUID strangers = organisation();
    User stranger = user(strangers, "TRAINER");
    trainer(strangers, stranger);
    String outsider = "Bearer " + jwtService.generateToken(stranger, gym(strangers));
    call(POST, evening + "/claim", outsider).andExpect(status().isBadRequest());
    assertThat(trainerOf(evening)).isNull();

    jdbc.update("UPDATE trainers SET is_active = false WHERE id = ?", ada);
    call(POST, evening + "/claim", adaToken).andExpect(status().isBadRequest());
  }

  // ---- managers ----

  @Test
  @DisplayName("a manager gives a session to a trainer, changes it and takes it away")
  void managerAssigns() throws Exception {
    update(evening, ada, 18).andExpect(status().isOk()).andExpect(jsonPath("$.data.trainerId").value(ada.toString()));
    update(evening, ada, 18).andExpect(status().isOk()); // doesn't clash with itself
    update(evening, bayo, 19).andExpect(status().isOk()).andExpect(jsonPath("$.data.trainerId").value(bayo.toString()));
    update(evening, null, 19).andExpect(status().isOk()).andExpect(jsonPath("$.data.trainerId").value(nullValue()));
  }

  @Test
  @DisplayName("an edit can't double-book a trainer, by assigning them or by moving the session")
  void editChecksClash() throws Exception {
    UUID morning = session(otherGymId, ada, inThreeDays.atTime(9, 0));
    update(evening, ada, 9).andExpect(status().isBadRequest());
    update(evening, ada, 18).andExpect(status().isOk());
    update(evening, ada, 9).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Trainer has another scheduled class in this time range"));
    assertThat(jdbc.queryForObject("SELECT start_time FROM class_schedules WHERE id = ?", LocalDateTime.class, evening))
        .isEqualTo(inThreeDays.atTime(18, 0));
    assertThat(trainerOf(morning)).isEqualTo(ada);
  }

  @Test
  @DisplayName("a session can't go to another organisation's trainer or to one who left, but keeps the one it has")
  void assignableTrainers() throws Exception {
    UUID strangers = organisation();
    update(evening, trainer(strangers, user(strangers, "TRAINER")), 18).andExpect(status().isBadRequest());

    update(evening, ada, 18).andExpect(status().isOk());
    jdbc.update("UPDATE trainers SET is_active = false WHERE id = ?", ada);
    update(evening, ada, 20).andExpect(status().isOk());
    UUID next = session(gymId, null, inThreeDays.atTime(8, 0));
    update(next, ada, 8).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Trainer must be one of the organisation's active trainers"));
  }

  @Test
  @DisplayName("trainers read the timetable but don't change it")
  void timetableIsReadOnly() throws Exception {
    call(GET, "gym/" + gymId, adaToken).andExpect(status().isOk())
        .andExpect(jsonPath("$.data[0].id").value(evening.toString()));
    update(adaToken, evening, ada, 18).andExpect(status().isForbidden());
    call(DELETE, evening.toString(), adaToken).andExpect(status().isForbidden());
    send(POST, "/api/class-schedules", adaToken, "{}").andExpect(status().isForbidden());
    send(POST, "/api/classes", adaToken, "{}").andExpect(status().isForbidden());
  }

  // ---- bookings ----

  @Test
  @DisplayName("they see who booked any session, and book, check in, check out and cancel only on their own")
  void bookings() throws Exception {
    UUID theirs = session(gymId, ada, inThreeDays.atTime(7, 0));
    UUID member = member();
    UUID onOther = booking(evening, member);
    String base = "/api/bookings/";

    send(GET, base + "schedule/" + evening, adaToken, "").andExpect(status().isOk())
        .andExpect(jsonPath("$.data[0].memberId").value(member.toString()));
    send(GET, base + "member/" + member, adaToken, "").andExpect(status().isOk());
    for (String action : List.of("/check-in", "/check-out", "/cancel")) {
      send(PUT, base + onOther + action, adaToken, "").andExpect(status().isForbidden());
    }
    send(POST, "/api/bookings", adaToken, bookingBody(evening, member())).andExpect(status().isForbidden());

    String body = send(POST, "/api/bookings", adaToken, bookingBody(theirs, member)).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString();
    String own = com.jayway.jsonpath.JsonPath.read(body, "$.data.id");
    send(PUT, base + own + "/check-in", adaToken, "").andExpect(status().isOk());
    send(PUT, base + own + "/check-out", adaToken, "").andExpect(status().isOk());
    send(PUT, base + booking(theirs, member()) + "/cancel", adaToken, "").andExpect(status().isOk());
  }

  // ---- their profile, gym and challenges ----

  @Test
  @DisplayName("they switch only their own accepting-clients setting, and still set challenges")
  void ownProfileAndChallenges() throws Exception {
    send(PATCH, "/api/trainers/" + ada + "/toggle-accepting", adaToken, "").andExpect(status().isOk());
    send(PATCH, "/api/trainers/" + bayo + "/toggle-accepting", adaToken, "").andExpect(status().isForbidden());
    send(PATCH, "/api/trainers/" + bayo + "/toggle-accepting", manager, "").andExpect(status().isOk());

    send(POST, "/api/challenges/gym/" + gymId, adaToken, """
        {"title":"Streak","targetClasses":3,"startDate":"%s","endDate":"%s"}""".formatted(inThreeDays, inThreeDays.plusDays(9)))
        .andExpect(status().isCreated());
  }

  @Test
  @DisplayName("they sign in to the gym that invited them, or the first active one when it has closed")
  void homeGym() throws Exception {
    assertThat(signedInGym(gymId)).isEqualTo(gymId);
    assertThat(signedInGym(otherGymId)).isEqualTo(otherGymId);
    jdbc.update("UPDATE gyms SET subscription_status = 'INACTIVE' WHERE id = ?", otherGymId);
    assertThat(signedInGym(otherGymId)).isEqualTo(gymId);
  }

  // ---- helpers ----

  /** The gym a trainer with this home gym gets a token for. */
  private UUID signedInGym(UUID homeGym) throws Exception {
    User user = user(orgId, "TRAINER");
    jdbc.update("UPDATE trainers SET home_gym_id = ? WHERE id = ?", homeGym, trainer(orgId, user));
    String body = mockMvc.perform(request(POST, "/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
            .content("{\"refreshToken\":\"%s\"}".formatted(jwtService.generateRefreshToken(user))))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    return jwtService.extractGymId(com.jayway.jsonpath.JsonPath.read(body, "$.data.accessToken"));
  }

  private static List<Integer> together(List<Callable<Integer>> calls) throws Exception {
    try (var pool = Executors.newFixedThreadPool(calls.size())) {
      List<Integer> results = new java.util.ArrayList<>();
      for (var f : pool.invokeAll(calls)) results.add(f.get());
      return results;
    }
  }

  private ResultActions update(UUID id, UUID trainerId, int hour) throws Exception {
    return update(manager, id, trainerId, hour);
  }

  private ResultActions update(String token, UUID id, UUID trainerId, int hour) throws Exception {
    return send(PUT, "/api/class-schedules/" + id, token, """
        {"gymId":"%s","trainerId":%s,"startTime":"%s","endTime":"%s"}""".formatted(gymId,
        trainerId == null ? "null" : "\"" + trainerId + "\"", inThreeDays.atTime(hour, 0), inThreeDays.atTime(hour, 30)));
  }

  private String bookingBody(UUID session, UUID member) {
    return """
        {"gymId":"%s","memberId":"%s","scheduleId":"%s"}""".formatted(gymId, member, session);
  }

  private ResultActions call(HttpMethod method, String path, String token) throws Exception {
    return send(method, "/api/class-schedules/" + path, token, "");
  }

  private ResultActions send(HttpMethod method, String path, String token, String json) throws Exception {
    return mockMvc.perform(request(method, path).header("Authorization", token)
        .contentType(MediaType.APPLICATION_JSON).content(json));
  }

  private String bearer(User user) {
    return "Bearer " + jwtService.generateToken(user, gymId);
  }

  private UUID trainerOf(UUID session) {
    return jdbc.queryForObject("SELECT trainer_id FROM class_schedules WHERE id = ?", UUID.class, session);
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

  private UUID trainer(UUID organisation, User user) {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO trainers (id, organisation_id, user_id) VALUES (?, ?, ?)", id, organisation, user.getId());
    return id;
  }

  private UUID member() {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO members (id, organisation_id, gym_id, user_id) VALUES (?, ?, ?, ?)",
        id, orgId, gymId, user(orgId, "MEMBER").getId());
    return id;
  }

  /** A half-hour session. */
  private UUID session(UUID gym, UUID trainer, LocalDateTime at) {
    UUID classId = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO classes (id, organisation_id, gym_id, name, duration_minutes, capacity) VALUES (?, ?, ?, 'Spin', 30, 10)",
        classId, orgId, gym);
    jdbc.update("""
        INSERT INTO class_schedules (id, organisation_id, gym_id, class_id, trainer_id, start_time, end_time)
        VALUES (?, ?, ?, ?, ?, ?, ?)
        """, id, orgId, gym, classId, trainer, at, at.plusMinutes(30));
    return id;
  }

  private UUID booking(UUID session, UUID member) {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO class_bookings (id, organisation_id, gym_id, member_id, class_schedule_id) VALUES (?, ?, ?, ?, ?)",
        id, orgId, gymId, member, session);
    return id;
  }
}
