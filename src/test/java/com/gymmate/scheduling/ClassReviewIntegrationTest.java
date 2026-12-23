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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.PUT;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Members rate and review the classes they attended; everyone in the organisation sees the result. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@DisplayName("Class reviews")
class ClassReviewIntegrationTest extends PostgresIntegrationTest {

  private static final String BOTH = """
      {"gymRating":4,"gymComment":" Clean and friendly ","trainerRating":5,"trainerComment":"Great cues"}""";

  @Autowired MockMvc mockMvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired UserRepository userRepository;
  @Autowired JwtService jwtService;

  private final LocalDateTime now = LocalDateTime.now(ZoneId.of("Africa/Lagos"));

  UUID orgId;
  UUID gymId;
  UUID otherGymId;
  UUID trainerId;
  UUID memberId;
  String member;
  String owner;

  @BeforeEach
  void seed() {
    orgId = organisation();
    gymId = gym(orgId);
    otherGymId = gym(orgId);
    trainerId = trainer(orgId);
    User user = user(orgId, "MEMBER", "Ada", "Obi");
    memberId = memberOf(user, orgId, gymId);
    member = bearer(user);
    owner = bearer(user(orgId, "GYM_OWNER", "Olu", "Owner"));
  }

  @Test
  @DisplayName("a member reviews a class they attended, and can change it")
  void reviewsAndEdits() throws Exception {
    UUID booking = attended(gymId, trainerId);
    bookings().andExpect(jsonPath("$.data[0].id").value(booking.toString()))
        .andExpect(jsonPath("$.data[0].status").value("CONFIRMED"))
        .andExpect(jsonPath("$.data[0].canReview").value(true))
        .andExpect(jsonPath("$.data[0].review").value(nullValue()));

    review(booking, member, BOTH).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.gymComment").value("Clean and friendly"))
        .andExpect(jsonPath("$.data.trainerId").value(trainerId.toString()));
    review(booking, member, "{\"gymRating\":2,\"trainerRating\":3,\"gymComment\":\" \"}").andExpect(status().isOk());

    bookings().andExpect(jsonPath("$.data[0].review.gymRating").value(2))
        .andExpect(jsonPath("$.data[0].review.gymComment").value(nullValue()))
        .andExpect(jsonPath("$.data[0].review.trainerRating").value(3));
    get("/gym/" + gymId + "/ratings", member).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.gym.average").value(2.0))
        .andExpect(jsonPath("$.data.gym.count").value(1))
        .andExpect(jsonPath("$.data.trainers[0].trainerId").value(trainerId.toString()))
        .andExpect(jsonPath("$.data.trainers[0].average").value(3.0));
  }

  @Test
  @DisplayName("only a class they were checked in to, once it is over, can be reviewed")
  void attendedOnly() throws Exception {
    UUID notCheckedIn = attended(gymId, null);
    jdbc.update("UPDATE class_bookings SET checked_in_at = NULL WHERE id = ?", notCheckedIn);
    UUID noShow = attended(gymId, null);
    jdbc.update("UPDATE class_bookings SET status = 'NO_SHOW' WHERE id = ?", noShow);
    UUID cancelled = attended(gymId, null);
    jdbc.update("UPDATE class_bookings SET status = 'CANCELLED' WHERE id = ?", cancelled);
    UUID stillOn = booking(memberId, orgId, gymId, null, now.minusMinutes(10));

    bookings().andExpect(jsonPath("$.data[*].canReview", contains(false, false, false, false)));
    for (UUID booking : new UUID[] {notCheckedIn, noShow, cancelled, stillOn}) {
      review(booking, member, "{\"gymRating\":4}").andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.message").value("You can review a class once you've attended it"));
    }
    jdbc.update("UPDATE class_bookings SET status = 'COMPLETED' WHERE id = ?", stillOn); // checked out early
    review(stillOn, member, "{\"gymRating\":4}").andExpect(status().isOk());
  }

  @Test
  @DisplayName("a class with a trainer needs a trainer rating; one without ignores it")
  void trainerRating() throws Exception {
    review(attended(gymId, trainerId), member, "{\"gymRating\":4}").andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Rate the trainer too"));
    review(attended(gymId, null), member, BOTH).andExpect(status().isOk())
        .andExpect(jsonPath("$.data.trainerRating").value(nullValue()))
        .andExpect(jsonPath("$.data.trainerComment").value(nullValue()));
  }

  @Test
  @DisplayName("ratings are 1 to 5 and comments at most 1,000 characters")
  void limits() throws Exception {
    UUID booking = attended(gymId, null);
    review(booking, member, "{}").andExpect(status().isBadRequest());
    review(booking, member, "{\"gymRating\":0}").andExpect(status().isBadRequest());
    review(booking, member, "{\"gymRating\":6}").andExpect(status().isBadRequest());
    review(booking, member, "{\"gymRating\":5,\"gymComment\":\"" + "a".repeat(1001) + "\"}").andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName("the review stays with the trainer who taught, whoever has the session later")
  void keepsTrainer() throws Exception {
    UUID booking = attended(gymId, trainerId);
    review(booking, member, BOTH);
    jdbc.update("UPDATE class_schedules SET trainer_id = ? WHERE id = (SELECT class_schedule_id FROM class_bookings WHERE id = ?)",
        trainer(orgId), booking);
    review(booking, member, BOTH).andExpect(jsonPath("$.data.trainerId").value(trainerId.toString()));
  }

  @Test
  @DisplayName("members read comments signed with a first name; staff see who and which class")
  void whoSeesWhat() throws Exception {
    review(attended(gymId, trainerId), member, BOTH);
    review(attended(gymId, trainerId), member, "{\"gymRating\":3,\"trainerRating\":4}"); // no words: not listed

    for (String path : new String[] {"/gym/" + gymId, "/trainer/" + trainerId}) {
      get(path, member).andExpect(status().isOk())
          .andExpect(jsonPath("$.data.reviews.length()").value(1))
          .andExpect(jsonPath("$.data.reviews[0].firstName").value("Ada"))
          .andExpect(jsonPath("$.data.hasMore").value(false))
          .andExpect(content().string(not(containsString("Obi"))))
          .andExpect(content().string(not(containsString(memberId.toString()))));
    }
    get("/gym/" + gymId, member).andExpect(jsonPath("$.data.reviews[0].comment").value("Clean and friendly"));
    get("/trainer/" + trainerId, member).andExpect(jsonPath("$.data.reviews[0].comment").value("Great cues"))
        .andExpect(jsonPath("$.data.reviews[0].rating").value(5));

    for (String role : new String[] {"STAFF", "MANAGER", "TRAINER", "GYM_OWNER"}) {
      get("/gym/" + gymId + "/staff", bearer(user(orgId, role, "S", "T"))).andExpect(status().isOk())
          .andExpect(jsonPath("$.data.reviews.length()").value(2))
          .andExpect(jsonPath("$.data.reviews[1].memberName").value("Ada Obi"))
          .andExpect(jsonPath("$.data.reviews[1].className").value("Spin"));
    }
    get("/gym/" + gymId + "/staff", member).andExpect(status().isForbidden());
  }

  @Test
  @DisplayName("an owner hides comments and shows them again; the stars count throughout")
  void hiding() throws Exception {
    review(attended(gymId, trainerId), member, BOTH);
    UUID id = jdbc.queryForObject("SELECT id FROM class_reviews WHERE gym_id = ?", UUID.class, gymId);
    String path = "/" + id + "/visibility";
    for (String role : new String[] {"MANAGER", "STAFF", "TRAINER", "MEMBER"}) {
      put(path, bearer(user(orgId, role, "S", "T")), "{\"commentsHidden\":true}").andExpect(status().isForbidden());
    }

    put(path, owner, "{\"commentsHidden\":true}").andExpect(status().isOk());
    get("/gym/" + gymId, member).andExpect(jsonPath("$.data.reviews").isEmpty());
    get("/trainer/" + trainerId, member).andExpect(jsonPath("$.data.reviews").isEmpty());
    get("/gym/" + gymId + "/ratings", member).andExpect(jsonPath("$.data.gym.count").value(1));
    get("/gym/" + gymId + "/staff", owner).andExpect(jsonPath("$.data.reviews[0].commentsHidden").value(true));

    put(path, owner, "{\"commentsHidden\":false}").andExpect(status().isOk());
    get("/gym/" + gymId, member).andExpect(jsonPath("$.data.reviews.length()").value(1));
  }

  @Test
  @DisplayName("a class at another gym of the organisation counts for that gym, and for its trainer everywhere")
  void anotherGym() throws Exception {
    UUID booking = attended(otherGymId, trainerId);
    jdbc.update("UPDATE class_bookings SET gym_id = ? WHERE id = ?", gymId, booking); // booked from the home gym
    bookings().andExpect(jsonPath("$.data[0].canReview").value(true));
    review(booking, member, BOTH).andExpect(status().isOk());

    bookings().andExpect(jsonPath("$.data[0].review.gymRating").value(4));
    get("/gym/" + otherGymId + "/ratings", member).andExpect(jsonPath("$.data.gym.count").value(1));
    get("/gym/" + gymId + "/ratings", member).andExpect(jsonPath("$.data.gym.count").value(0))
        .andExpect(jsonPath("$.data.trainers[0].count").value(1));
    get("/gym/" + otherGymId, member).andExpect(jsonPath("$.data.reviews[0].firstName").value("Ada"));
  }

  @Test
  @DisplayName("nobody reviews someone else's class, and another organisation sees nothing")
  void isolation() throws Exception {
    UUID booking = attended(gymId, trainerId);
    User other = user(orgId, "MEMBER", "Bo", "B");
    memberOf(other, orgId, gymId);
    review(booking, bearer(other), BOTH).andExpect(status().isNotFound());
    review(booking, owner, BOTH).andExpect(status().isForbidden());
    review(booking, member, BOTH).andExpect(status().isOk());
    UUID id = jdbc.queryForObject("SELECT id FROM class_reviews WHERE booking_id = ?", UUID.class, booking);

    UUID strangers = organisation();
    UUID strangersGym = gym(strangers);
    User outsider = user(strangers, "MEMBER", "X", "Y");
    memberOf(outsider, strangers, strangersGym);
    String outside = "Bearer " + jwtService.generateToken(outsider, strangersGym);
    String outsideOwner = "Bearer " + jwtService.generateToken(user(strangers, "GYM_OWNER", "X", "Z"), strangersGym);
    review(booking, outside, BOTH).andExpect(status().isNotFound());
    get("/gym/" + gymId, outside).andExpect(status().isNotFound());
    get("/gym/" + gymId + "/ratings", outside).andExpect(status().isNotFound());
    get("/trainer/" + trainerId, outside).andExpect(status().isNotFound());
    get("/gym/" + gymId + "/staff", outsideOwner).andExpect(status().isNotFound());
    put("/" + id + "/visibility", outsideOwner, "{\"commentsHidden\":true}").andExpect(status().isNotFound());
    get("/gym/" + strangersGym + "/ratings", outside).andExpect(jsonPath("$.data.trainers").isEmpty());
  }

  @Test
  @DisplayName("comments come 20 a page, newest first")
  void pages() throws Exception {
    for (int i = 0; i < 21; i++) {
      review(attended(gymId, null), member, "{\"gymRating\":5,\"gymComment\":\"n" + i + "\"}").andExpect(status().isOk());
    }
    get("/gym/" + gymId, member).andExpect(jsonPath("$.data.reviews.length()").value(20))
        .andExpect(jsonPath("$.data.reviews[0].comment").value("n20"))
        .andExpect(jsonPath("$.data.hasMore").value(true));
    get("/gym/" + gymId + "?page=1", member).andExpect(jsonPath("$.data.reviews[*].comment", contains("n0")))
        .andExpect(jsonPath("$.data.hasMore").value(false));
    get("/gym/" + gymId + "?page=-1", member).andExpect(jsonPath("$.data.reviews[0].comment").value("n20"));
  }

  // ---- helpers ----

  private ResultActions review(UUID booking, String bearer, String json) throws Exception {
    return put("/booking/" + booking, bearer, json);
  }

  private ResultActions bookings() throws Exception {
    return mockMvc.perform(request(GET, "/api/bookings/member/" + memberId).header("Authorization", member)).andExpect(status().isOk());
  }

  private ResultActions get(String path, String bearer) throws Exception {
    return send(GET, path, bearer, "");
  }

  private ResultActions put(String path, String bearer, String json) throws Exception {
    return send(PUT, path, bearer, json);
  }

  private ResultActions send(HttpMethod method, String path, String bearer, String json) throws Exception {
    return mockMvc.perform(request(method, "/api/reviews" + path).header("Authorization", bearer)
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

  private UUID trainer(UUID organisation) {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO trainers (id, organisation_id, user_id) VALUES (?, ?, ?)", id, organisation,
        user(organisation, "TRAINER", "Tee", "Trainer").getId());
    return id;
  }

  /** A class that ended yesterday, that the member was checked in to. */
  private UUID attended(UUID gym, UUID trainer) {
    return booking(memberId, orgId, gym, trainer, now.minusDays(1));
  }

  private UUID booking(UUID member, UUID organisation, UUID gym, UUID trainer, LocalDateTime at) {
    UUID classId = UUID.randomUUID();
    UUID scheduleId = UUID.randomUUID();
    UUID bookingId = UUID.randomUUID();
    jdbc.update("INSERT INTO classes (id, organisation_id, gym_id, name, duration_minutes, capacity) VALUES (?, ?, ?, 'Spin', 45, 10)",
        classId, organisation, gym);
    jdbc.update("""
        INSERT INTO class_schedules (id, organisation_id, gym_id, class_id, trainer_id, start_time, end_time)
        VALUES (?, ?, ?, ?, ?, ?, ?)
        """, scheduleId, organisation, gym, classId, trainer, at, at.plusMinutes(45));
    jdbc.update("""
        INSERT INTO class_bookings (id, organisation_id, gym_id, member_id, class_schedule_id, status, checked_in_at)
        VALUES (?, ?, ?, ?, ?, 'CONFIRMED', ?)
        """, bookingId, organisation, gym, member, scheduleId, at);
    return bookingId;
  }
}
