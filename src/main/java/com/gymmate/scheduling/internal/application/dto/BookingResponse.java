package com.gymmate.scheduling.internal.application.dto;

import com.gymmate.scheduling.internal.domain.ClassBooking;
import java.time.LocalDateTime;
import java.util.UUID;

public record BookingResponse(
  UUID id,
  UUID memberId,
  UUID classScheduleId,
  LocalDateTime bookingDate,
  String status,
  Integer creditsUsed,
  String memberNotes,
  LocalDateTime checkedInAt,
  LocalDateTime checkedOutAt
) {
  public static BookingResponse from(ClassBooking b) {
    return new BookingResponse(
      b.getId(),
      b.getMemberId(),
      b.getClassScheduleId(),
      b.getBookingDate(),
      b.getStatus().name(),
      b.getCreditsUsed(),
      b.getMemberNotes(),
      b.getCheckedInAt(),
      b.getCheckedOutAt()
    );
  }
}
