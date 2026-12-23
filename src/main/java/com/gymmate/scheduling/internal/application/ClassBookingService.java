package com.gymmate.scheduling.internal.application;

import com.gymmate.scheduling.internal.domain.ClassBooking;
import com.gymmate.scheduling.internal.domain.ClassSchedule;
import com.gymmate.scheduling.internal.domain.GymClass;
import com.gymmate.scheduling.internal.application.port.ClassBookingRepository;
import com.gymmate.scheduling.internal.application.port.ClassScheduleRepository;
import com.gymmate.scheduling.internal.application.port.GymClassRepository;
import com.gymmate.membership.api.MembershipApi;
import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.organisation.api.dto.GymSummary;
import com.gymmate.shared.constants.BookingStatus;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ClassBookingService {

  private final ClassBookingRepository bookingRepository;
  private final ClassScheduleRepository scheduleRepository;
  private final GymClassRepository classRepository;
  private final MembershipApi membershipApi;
  private final OrganisationApi organisationApi;

  /** The last place on earth where a given wall-clock time comes round. */
  private static final ZoneId LATEST_ZONE = ZoneOffset.ofHours(-12);

  /**
   * Books a place. A full session takes no more bookings, and booking closes when it starts.
   */
  public ClassBooking createBooking(UUID gymId, UUID memberId, UUID scheduleId, String memberNotes) {
    // validate schedule
    ClassSchedule schedule = scheduleRepository.findById(scheduleId)
      .orElseThrow(() -> new ResourceNotFoundException("ClassSchedule", scheduleId.toString()));

    if (!schedule.isScheduled()) {
      throw new DomainException("SCHEDULE_NOT_AVAILABLE", "Class schedule is not open for booking");
    }
    if (!schedule.getStartTime().isAfter(nowAt(gymId))) {
      throw new DomainException("SCHEDULE_STARTED", "This class has already started");
    }

    // prevent duplicate booking; a cancelled one doesn't stop the member booking again
    if (bookingRepository.existsUncancelledByClassScheduleIdAndMemberId(scheduleId, memberId)) {
      throw new DomainException("ALREADY_BOOKED", "Member already has a booking for this schedule");
    }

    // Atomically claim a seat: the conditional UPDATE only succeeds while
    // bookedCount < capacity, closing the read-then-write race the old
    // countConfirmedByScheduleId check had. A caller should hold the Redisson lock
    // (see ClassBookingCoordinator) so members rarely race for the last seat, but the DB is the actual guarantee either way — the trigger
    // in V13__Booking_Capacity_Constraints.sql rejects any bookedCount > capacity that
    // slips through regardless of caller behavior.
    int effectiveCapacity = resolveEffectiveCapacity(schedule);
    boolean hasSpace = effectiveCapacity > 0
        && scheduleRepository.incrementBookedCountIfCapacityAvailable(scheduleId, effectiveCapacity) == 1;

    if (!hasSpace) {
      throw new DomainException("CLASS_FULL", "This class is full");
    }

    ClassBooking booking = ClassBooking.builder()
      .memberId(memberId)
      .classScheduleId(scheduleId)
      .memberNotes(memberNotes)
      .status(BookingStatus.CONFIRMED)
      .build();

    // attempt to deduct membership credit if present
    if (membershipApi.consumeClassCredit(memberId)) {
      booking.setCreditsUsed(1);
    }

    booking.setBookingDate(LocalDateTime.now());
    ClassBooking saved = bookingRepository.save(booking);
    log.info("Created booking {} for schedule {} member {}", saved.getId(), scheduleId, memberId);
    return saved;
  }

  public ClassBooking getBooking(UUID bookingId) {
    return bookingRepository.findById(bookingId)
      .orElseThrow(() -> new ResourceNotFoundException("ClassBooking", bookingId.toString()));
  }

  public List<ClassBooking> getBookingsByMember(UUID memberId) {
    return bookingRepository.findByMemberId(memberId);
  }

  public List<ClassBooking> getBookingsBySchedule(UUID scheduleId) {
    return bookingRepository.findByClassScheduleId(scheduleId);
  }

  /**
   * Cancels a booking. A confirmed one frees its place for someone else to book.
   */
  public ClassBooking cancelBooking(UUID bookingId, String reason) {
    ClassBooking booking = getBooking(bookingId);

    if (booking.getStatus() == BookingStatus.CANCELLED) {
      throw new DomainException("ALREADY_CANCELLED", "Booking already cancelled");
    }

    boolean wasConfirmed = booking.getStatus() == BookingStatus.CONFIRMED;
    booking.cancel(reason);
    bookingRepository.save(booking);

    if (wasConfirmed) {
      // Release the seat this booking held.
      scheduleRepository.decrementBookedCount(booking.getClassScheduleId());
    }

    return booking;
  }

  /**
   * Resolve the capacity that applies to a schedule: per-instance override if set,
   * otherwise the parent class's capacity. Integer.MAX_VALUE means unlimited.
   */
  private int resolveEffectiveCapacity(ClassSchedule schedule) {
    Integer capacity = schedule.getCapacityOverride();
    if (capacity == null) {
      UUID classId = schedule.getClassId();
      GymClass gymClass = classRepository.findById(classId)
        .orElseThrow(() -> new ResourceNotFoundException("GymClass", classId.toString()));
      capacity = gymClass.getCapacity();
    }
    return capacity == null ? Integer.MAX_VALUE : capacity;
  }

  /**
   * The gym's wall-clock time, which is what session times are stored in. UTC is what a gym
   * has when nobody set its time zone, so it counts as unknown: then a session has started
   * only once that time has passed everywhere, and no gym's booking closes too early.
   */
  private LocalDateTime nowAt(UUID gymId) {
    return LocalDateTime.now(organisationApi.findGym(gymId)
        .map(GymSummary::timezone)
        .filter(zone -> !zone.isBlank() && !"UTC".equalsIgnoreCase(zone))
        .flatMap(ClassBookingService::zone)
        .orElse(LATEST_ZONE));
  }

  private static Optional<ZoneId> zone(String id) {
    try {
      return Optional.of(ZoneId.of(id));
    } catch (DateTimeException e) {
      return Optional.empty();
    }
  }

  public ClassBooking checkIn(UUID bookingId) {
    ClassBooking booking = getBooking(bookingId);
    if (!booking.isConfirmed()) {
      throw new DomainException("NOT_CONFIRMED", "Only confirmed bookings can be checked in");
    }
    booking.checkIn();
    return bookingRepository.save(booking);
  }

  public ClassBooking checkOut(UUID bookingId) {
    ClassBooking booking = getBooking(bookingId);
    if (!booking.isCheckedIn()) {
      throw new DomainException("NOT_CHECKED_IN", "Member has not checked in");
    }
    booking.checkOut();
    return bookingRepository.save(booking);
  }
}
