package com.gymmate.scheduling.internal.infrastructure.scheduling;

import com.gymmate.scheduling.internal.application.ClassAttendanceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Settles who came to the sessions that are over. */
@Component
@RequiredArgsConstructor
@Slf4j
public class AttendanceScheduledTask {

  private final ClassAttendanceService attendanceService;

  @Scheduled(cron = "${app.classes.attendance-cron:0 */15 * * * *}")
  public void closeFinishedSessions() {
    try {
      int settled = attendanceService.closeFinishedSessions();
      if (settled > 0) log.info("Settled attendance for {} class bookings", settled);
    } catch (Exception e) {
      log.error("Error settling class attendance", e);
    }
  }
}
