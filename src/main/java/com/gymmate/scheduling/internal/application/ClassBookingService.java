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

import java.time.LocalDateTime;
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

  /**
   * Books a place. A full session takes no more bookings. Members can book until it starts;
   * staff until it ends, for someone who turns up without a booking.
   */
  public ClassBooking createBooking(UUID gymId, UUID memberId, UUID scheduleId, String memberNotes, boolean byStaff) {
    // validate schedule
    ClassSchedule schedule = scheduleRepository.findById(scheduleId)
      .orElseThrow(() -> new ResourceNotFoundException("ClassSchedule", scheduleId.toString()));

    if (!schedule.isScheduled()) {
      throw new DomainException("SCHEDULE_NOT_AVAILABLE", "Class schedule is not open for booking");
    }
    LocalDateTime now = GymTime.earliestNow(organisationApi.findGym(gymId));
    if (byStaff && !schedule.getEndTime().isAfter(now)) {
      throw new DomainException("SCHEDULE_ENDED", "This class is over");
    }
    if (!byStaff && !schedule.getStartTime().isAfter(now)) {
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
    // Another organisation's session counts as having none.
    return scheduleRepository.existsById(scheduleId) ? bookingRepository.findByClassScheduleId(scheduleId) : List.of();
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
   * Staff check a member in, also one marked as not having come. Checking in again changes nothing.
   */
  public ClassBooking checkIn(UUID bookingId) {
    ClassBooking booking = getBooking(bookingId);
    if (!booking.isConfirmed() && booking.getStatus() != BookingStatus.NO_SHOW) {
      throw new DomainException("NOT_CONFIRMED", "Only confirmed bookings can be checked in");
    }
    if (booking.hasAttended()) {
      return booking;
    }
    ClassSchedule session = requireSession(booking);
    Optional<GymSummary> gym = organisationApi.findGym(session.getGymId());
    booking.checkIn(GymTime.now(gym));
    if (!session.getEndTime().isAfter(GymTime.earliestNow(gym))) {
      booking.complete();
    }
    return bookingRepository.save(booking);
  }

  /** Staff note that a member didn't come, or that checking them in was a mistake. */
  public ClassBooking markNoShow(UUID bookingId) {
    ClassBooking booking = getBooking(bookingId);
    if (booking.getStatus() == BookingStatus.NO_SHOW) {
      return booking;
    }
    if (!booking.isConfirmed() && booking.getStatus() != BookingStatus.COMPLETED) {
      throw new DomainException("NOT_CONFIRMED", "Only confirmed bookings can be marked as not attended");
    }
    ClassSchedule session = requireSession(booking);
    if (session.getStartTime().isAfter(GymTime.latestNow(organisationApi.findGym(session.getGymId())))) {
      throw new DomainException("SCHEDULE_NOT_STARTED", "This class hasn't started yet");
    }
    booking.markNoShow();
    return bookingRepository.save(booking);
  }

  public ClassBooking checkOut(UUID bookingId) {
    ClassBooking booking = getBooking(bookingId);
    if (!booking.isCheckedIn()) {
      throw new DomainException("NOT_CHECKED_IN", "Member has not checked in");
    }
    booking.checkOut(GymTime.now(organisationApi.findGym(requireSession(booking).getGymId())));
    return bookingRepository.save(booking);
  }

  private ClassSchedule requireSession(ClassBooking booking) {
    return scheduleRepository.findById(booking.getClassScheduleId())
        .orElseThrow(() -> new ResourceNotFoundException("ClassSchedule", booking.getClassScheduleId().toString()));
  }
}
