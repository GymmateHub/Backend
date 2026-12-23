package com.gymmate.scheduling;

import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.port.UserRepository;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import javax.sql.DataSource;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A class is filed under one of its own gym's categories or none, and an edit can change which. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@DisplayName("A class's category")
class ClassCategoryAssignmentIntegrationTest extends PostgresIntegrationTest {

  @Autowired MockMvc mockMvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;
  @Autowired UserRepository userRepository;
  @Autowired JwtService jwtService;

  UUID orgId;
  UUID gymId;
  UUID yoga;
  UUID cardio;
  UUID otherGymsCategory;
  String owner;

  @BeforeEach
  void seed() {
    orgId = UUID.randomUUID();
    gymId = UUID.randomUUID();
    UUID otherGymId = UUID.randomUUID();
    jdbc.update("INSERT INTO organisations (id, name, slug) VALUES (?, 'Acme', ?)", orgId, "org-" + orgId);
    jdbc.update("""
        INSERT INTO subscriptions (organisation_id, tier_id, status, current_period_start, current_period_end)
        SELECT ?, id, 'ACTIVE', now(), now() + interval '30 days' FROM subscription_tiers WHERE name = 'starter'
        """, orgId);
    jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug) VALUES (?, ?, 'Acme Lekki', ?)",
        gymId, orgId, "gym-" + gymId);
    jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug) VALUES (?, ?, 'Acme Ikeja', ?)",
        otherGymId, orgId, "gym-" + otherGymId);
    yoga = category(gymId, "Yoga");
    cardio = category(gymId, "Cardio");
    otherGymsCategory = category(otherGymId, "Boxing");
    owner = bearer("GYM_OWNER");
  }

  @Test
  @DisplayName("a class created without one has none, instead of a made-up id")
  void createdWithoutCategory() throws Exception {
    create("Spin", null).andExpect(status().isCreated()).andExpect(jsonPath("$.data.categoryId").value(nullValue()));
    create("Row", "general").andExpect(status().isCreated()).andExpect(jsonPath("$.data.categoryId").value(nullValue()));

    assertThat(jdbc.queryForObject("SELECT count(*) FROM classes WHERE gym_id = ? AND category_id IS NOT NULL",
        Integer.class, gymId)).isZero();
  }

  @Test
  @DisplayName("a class created in one of the gym's categories keeps it")
  void createdInCategory() throws Exception {
    create("Morning Flow", yoga.toString())
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.data.categoryId").value(yoga.toString()));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"another gym's", "unknown", "not an id"})
  @DisplayName("a class isn't created in a category that isn't the gym's")
  void createdInForeignCategory(String kind) throws Exception {
    String categoryId = switch (kind) {
      case "another gym's" -> otherGymsCategory.toString();
      case "unknown" -> UUID.randomUUID().toString();
      default -> "yoga";
    };

    create("Spin", categoryId)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Category must be one of the gym's categories"));
    assertThat(jdbc.queryForObject("SELECT count(*) FROM classes WHERE gym_id = ?", Integer.class, gymId)).isZero();
  }

  @Test
  @DisplayName("an edit sets, changes and removes the category, and keeps it when left out")
  void editChangesCategory() throws Exception {
    UUID id = createdId("Spin", null);

    update(id, "\"categoryId\":\"" + cardio + "\",").andExpect(status().isOk())
        .andExpect(jsonPath("$.data.categoryId").value(cardio.toString()));
    update(id, "\"categoryId\":\"" + yoga + "\",").andExpect(status().isOk())
        .andExpect(jsonPath("$.data.categoryId").value(yoga.toString()));
    update(id, "").andExpect(status().isOk())
        .andExpect(jsonPath("$.data.categoryId").value(yoga.toString()))
        .andExpect(jsonPath("$.data.name").value("Spin Plus"));
    update(id, "\"categoryId\":\"\",").andExpect(status().isOk())
        .andExpect(jsonPath("$.data.categoryId").value(nullValue()));

    assertThat(categoryOf(id)).isNull();
  }

  @Test
  @DisplayName("an edit can't move a class into another gym's category, and changes nothing when it tries")
  void editRefusesForeignCategory() throws Exception {
    UUID id = createdId("Spin", yoga.toString());

    update(id, "\"categoryId\":\"" + otherGymsCategory + "\",")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Category must be one of the gym's categories"));

    assertThat(categoryOf(id)).isEqualTo(yoga);
    assertThat(jdbc.queryForObject("SELECT name FROM classes WHERE id = ?", String.class, id)).isEqualTo("Spin");
  }

  @Test
  @DisplayName("deleting a category leaves its classes without one")
  void deletingCategory() throws Exception {
    UUID id = createdId("Spin", cardio.toString());

    mockMvc.perform(delete("/api/class-categories/" + cardio).header("Authorization", owner))
        .andExpect(status().is2xxSuccessful());

    assertThat(categoryOf(id)).isNull();
  }

  @Test
  @DisplayName("V32 clears category ids that match no category and keeps the rest")
  void migrationClearsMadeUpIds() {
    jdbc.execute("ALTER TABLE classes DROP CONSTRAINT fk_classes_category");
    try {
      UUID madeUp = gymClass(UUID.randomUUID());
      UUID real = gymClass(yoga);
      UUID none = gymClass(null);

      new ResourceDatabasePopulator(new ClassPathResource("db/migration/V32__Class_Category_Must_Exist.sql"))
          .execute(dataSource);

      assertThat(categoryOf(madeUp)).isNull();
      assertThat(categoryOf(real)).isEqualTo(yoga);
      assertThat(categoryOf(none)).isNull();
    } finally {
      // Leave the constraint as the migration made it, even if the script failed partway.
      jdbc.execute("""
          DO $$ BEGIN
            IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_classes_category') THEN
              UPDATE classes c SET category_id = NULL WHERE c.category_id IS NOT NULL
                AND NOT EXISTS (SELECT 1 FROM class_categories cc WHERE cc.id = c.category_id);
              ALTER TABLE classes ADD CONSTRAINT fk_classes_category
                FOREIGN KEY (category_id) REFERENCES class_categories (id) ON DELETE SET NULL;
            END IF;
          END $$""");
    }
  }

  private ResultActions create(String name, String categoryId) throws Exception {
    String category = categoryId == null ? "" : ",\"categoryId\":\"" + categoryId + "\"";
    return mockMvc.perform(post("/api/classes").header("Authorization", owner)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"gymId\":\"%s\",\"name\":\"%s\",\"durationMinutes\":45,\"capacity\":12%s}"
            .formatted(gymId, name, category)));
  }

  private UUID createdId(String name, String categoryId) throws Exception {
    String body = create(name, categoryId).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    return UUID.fromString(com.jayway.jsonpath.JsonPath.read(body, "$.data.id"));
  }

  /** {@code categoryField} is the request's categoryId member with its trailing comma, or empty to leave it out. */
  private ResultActions update(UUID id, String categoryField) throws Exception {
    return mockMvc.perform(put("/api/classes/" + id).header("Authorization", owner)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{" + categoryField + "\"name\":\"Spin Plus\",\"durationMinutes\":45,\"capacity\":12}"));
  }

  private UUID category(UUID gym, String name) {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO class_categories (id, organisation_id, gym_id, name) VALUES (?, ?, ?, ?)",
        id, orgId, gym, name);
    return id;
  }

  private UUID gymClass(UUID categoryId) {
    UUID id = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO classes (id, organisation_id, gym_id, category_id, name, duration_minutes)
        VALUES (?, ?, ?, ?, ?, 60)
        """, id, orgId, gymId, categoryId, "Class " + id);
    return id;
  }

  private UUID categoryOf(UUID classId) {
    return jdbc.queryForObject("SELECT category_id FROM classes WHERE id = ?", UUID.class, classId);
  }

  private String bearer(String role) {
    UUID id = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO users (id, organisation_id, email, first_name, last_name, role, status, email_verified)
        VALUES (?, ?, ?, 'Test', 'User', ?, 'ACTIVE', true)
        """, id, orgId, id + "@test.local", role);
    User user = userRepository.findById(id).orElseThrow();
    return "Bearer " + jwtService.generateToken(user, gymId);
  }
}
