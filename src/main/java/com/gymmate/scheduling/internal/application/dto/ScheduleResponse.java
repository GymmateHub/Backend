package com.gymmate.scheduling.internal.application.dto;

import com.gymmate.scheduling.internal.domain.ClassSchedule;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

public record ScheduleResponse(
    UUID id,
    UUID gymId,
    UUID classId,
    UUID trainerId,
    UUID areaId,
    LocalDateTime startTime,
    LocalDateTime endTime,
    Integer capacityOverride,
    // Confirmed bookings.
    Integer bookedCount,
    BigDecimal priceOverride,
    String status,
    // extra fields
    String cancellationReason,
    // From then until the end, members can check in by scanning the session's code.
    LocalDateTime checkInOpensAt,
    // For staff only: see withoutStaffNotes.
    String instructorNotes,
    String adminNotes
) {

  public static ScheduleResponse from(ClassSchedule s) {
    return new ScheduleResponse(
        s.getId(),
        s.getGymId(),
        s.getClassId(),
        s.getTrainerId(),
        s.getAreaId(),
        s.getStartTime(),
        s.getEndTime(),
        s.getCapacityOverride(),
        s.getBookedCount(),
        s.getPriceOverride(),
        s.getStatus() == null ? null : s.getStatus().name(),
        s.getCancellationReason(),
        s.checkInOpensAt(),
        s.getInstructorNotes(),
        s.getAdminNotes());
  }

  /** The same schedule without what staff write for each other, for members. */
  public ScheduleResponse withoutStaffNotes() {
    return new ScheduleResponse(id, gymId, classId, trainerId, areaId, startTime, endTime, capacityOverride, bookedCount,
        priceOverride, status, cancellationReason, checkInOpensAt, null, null);
  }
}
