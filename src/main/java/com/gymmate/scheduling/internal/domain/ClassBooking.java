package com.gymmate.scheduling.internal.domain;

import com.gymmate.shared.constants.BookingStatus;
import com.gymmate.shared.domain.GymScopedEntity;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * ClassBooking entity representing a member's booking for a class.
 * Extends GymScopedJpaEntity for automatic organisation and gym filtering.
 */
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Data
@EqualsAndHashCode(callSuper = true)
@Builder
public class ClassBooking extends GymScopedEntity {

  // Note: gymId is inherited from GymScopedJpaEntity
  // Note: organisationId is inherited from TenantEntity (via GymScopedJpaEntity)
  private UUID memberId;

  private UUID classScheduleId;

  @Builder.Default
  private LocalDateTime bookingDate = LocalDateTime.now();

  @Builder.Default
  private BookingStatus status = BookingStatus.CONFIRMED;

  // Payment
  @Builder.Default
  private Integer creditsUsed = 1;

  @Builder.Default
  private BigDecimal amountPaid = BigDecimal.ZERO;

  // Attendance
  private LocalDateTime checkedInAt;

  private LocalDateTime checkedOutAt;

  // Cancellation
  private LocalDateTime cancelledAt;

  private String cancellationReason;

  // Notes
  private String memberNotes;

  /** @param at the gym's wall-clock time, like the session's */
  public void checkIn(LocalDateTime at) {
    this.checkedInAt = at;
    this.status = BookingStatus.CONFIRMED;
  }

  /** @param at the gym's wall-clock time, like the session's */
  public void checkOut(LocalDateTime at) {
    this.checkedOutAt = at;
    this.status = BookingStatus.COMPLETED;
  }

  /** They were there, and the session is over. */
  public void complete() {
    this.status = BookingStatus.COMPLETED;
  }

  public void cancel(String reason) {
    this.status = BookingStatus.CANCELLED;
    this.cancelledAt = LocalDateTime.now();
    this.cancellationReason = reason;
  }

  /** They didn't come; a check-in made by mistake goes with it. */
  public void markNoShow() {
    this.checkedInAt = null;
    this.checkedOutAt = null;
    this.status = BookingStatus.NO_SHOW;
  }

  public boolean isConfirmed() {
    return status == BookingStatus.CONFIRMED;
  }

  public boolean isCheckedIn() {
    return checkedInAt != null;
  }

  public boolean hasAttended() {
    return isCheckedIn() && status != BookingStatus.CANCELLED && status != BookingStatus.NO_SHOW;
  }
}
