package com.gymmate.scheduling;

import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.port.UserRepository;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.support.PostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Members and staff read the same schedules; the instructor and admin notes are for staff only. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class ScheduleStaffNotesIntegrationTest extends PostgresIntegrationTest {

  private static final String INSTRUCTOR_NOTE = "Watch the new member's knee";
  private static final String ADMIN_NOTE = "Trainer paid double for this one";

  @Autowired MockMvc mockMvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired UserRepository userRepository;
  @Autowired JwtService jwtService;

  UUID orgId;
  UUID gymId;
  UUID scheduleId;

  @BeforeEach
  void seed() {
    orgId = UUID.randomUUID();
    gymId = UUID.randomUUID();
    scheduleId = UUID.randomUUID();
    UUID categoryId = UUID.randomUUID();
    UUID classId = UUID.randomUUID();
    jdbc.update("INSERT INTO organisations (id, name, slug) VALUES (?, 'Acme', ?)", orgId, "org-" + orgId);
    jdbc.update("""
        INSERT INTO subscriptions (organisation_id, tier_id, status, current_period_start, current_period_end)
        SELECT ?, id, 'ACTIVE', now(), now() + interval '30 days' FROM subscription_tiers WHERE name = 'starter'
        """, orgId);
    jdbc.update("INSERT INTO gyms (id, organisation_id, name, slug) VALUES (?, ?, 'Acme Lekki', ?)",
        gymId, orgId, "gym-" + gymId);
    jdbc.update("INSERT INTO class_categories (id, organisation_id, gym_id, name) VALUES (?, ?, ?, 'Cardio')",
        categoryId, orgId, gymId);
    jdbc.update("""
        INSERT INTO classes (id, organisation_id, gym_id, category_id, name, duration_minutes)
        VALUES (?, ?, ?, ?, 'Spin', 45)
        """, classId, orgId, gymId, categoryId);
    jdbc.update("""
        INSERT INTO class_schedules (id, organisation_id, gym_id, class_id, start_time, end_time, capacity_override,
            instructor_notes, admin_notes)
        VALUES (?, ?, ?, ?, now() + interval '1 day', now() + interval '1 day 45 minutes', 16, ?, ?)
        """, scheduleId, orgId, gymId, classId, INSTRUCTOR_NOTE, ADMIN_NOTE);
  }

  @Test
  void membersReadSchedulesWithoutTheNotes() throws Exception {
    User member = seedUser("MEMBER");

    read(member, "/api/class-schedules/gym/" + gymId)
        .andExpect(jsonPath("$.data[0].id").value(scheduleId.toString()))
        .andExpect(jsonPath("$.data[0].capacityOverride").value(16))
        .andExpect(jsonPath("$.data[0].bookedCount").value(0))
        .andExpect(content().string(not(containsString(INSTRUCTOR_NOTE))))
        .andExpect(content().string(not(containsString(ADMIN_NOTE))));
    read(member, "/api/class-schedules/" + scheduleId)
        .andExpect(jsonPath("$.data.id").value(scheduleId.toString()))
        .andExpect(content().string(not(containsString(INSTRUCTOR_NOTE))))
        .andExpect(content().string(not(containsString(ADMIN_NOTE))));
  }

  @ParameterizedTest
  @ValueSource(strings = {"GYM_OWNER", "MANAGER", "STAFF", "TRAINER"})
  void staffStillReadTheNotes(String role) throws Exception {
    User staff = seedUser(role);

    read(staff, "/api/class-schedules/gym/" + gymId)
        .andExpect(jsonPath("$.data[0].instructorNotes").value(INSTRUCTOR_NOTE))
        .andExpect(jsonPath("$.data[0].adminNotes").value(ADMIN_NOTE));
    read(staff, "/api/class-schedules/" + scheduleId)
        .andExpect(jsonPath("$.data.instructorNotes").value(INSTRUCTOR_NOTE))
        .andExpect(jsonPath("$.data.adminNotes").value(ADMIN_NOTE));
  }

  private ResultActions read(User user, String path) throws Exception {
    return mockMvc.perform(get(path).header("Authorization", "Bearer " + jwtService.generateToken(user, gymId)))
        .andExpect(status().isOk());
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
