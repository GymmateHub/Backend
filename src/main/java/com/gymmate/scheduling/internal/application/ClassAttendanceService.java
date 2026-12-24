package com.gymmate.scheduling.internal.application;

import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.organisation.api.dto.GymSummary;
import com.gymmate.scheduling.internal.application.dto.CheckInCodesResponse;
import com.gymmate.scheduling.internal.application.port.ClassBookingRepository;
import com.gymmate.scheduling.internal.application.port.ClassScheduleRepository;
import com.gymmate.scheduling.internal.domain.ClassBooking;
import com.gymmate.scheduling.internal.domain.ClassSchedule;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.UUID;

/**
 * Members checking themselves in by scanning the code on the session's screen, and settling who
 * came once a session is over. Staff check-in by hand is in {@link ClassBookingService}.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class ClassAttendanceService {

  /** Codes for a quarter of an hour, so the screen seldom has to ask. */
  private static final int CODES_AT_ONCE = 30;

  /** Staff have this long after a session to finish checking people in by hand. */
  static final Duration CLOSES_AFTER = Duration.ofHours(1);

  /** Sessions that ended longer ago than this stay as they were left. */
  static final Duration CLOSES_WITHIN = Duration.ofDays(1);

  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

  private final ClassScheduleRepository scheduleRepository;
  private final ClassBookingRepository bookingRepository;
  private final OrganisationApi organisationApi;
  private final CheckInCodes codes;

  @Transactional(readOnly = true)
  public CheckInCodesResponse codes(UUID sessionId) {
    ClassSchedule session = requireSession(sessionId);
    requireOpen(session, organisationApi.findGym(session.getGymId()));
    Instant now = Instant.now();
    return new CheckInCodesResponse(codes.from(sessionId, now, CODES_AT_ONCE),
        CheckInCodes.LIFETIME.toSeconds(), CheckInCodes.leftOfCurrent(now).toSeconds());
  }

  /** Checks the member in to a session they booked. Scanning again changes nothing. */
  public ClassBooking checkIn(UUID memberId, UUID sessionId, String code) {
    ClassSchedule session = requireSession(sessionId);
    Optional<GymSummary> gym = organisationApi.findGym(session.getGymId());
    requireOpen(session, gym);
    if (!codes.isValid(sessionId, code, Instant.now())) {
      throw new DomainException("CHECK_IN_CODE_EXPIRED", "This code has expired. Scan the one on the screen now");
    }
    ClassBooking booking = bookingRepository.findUncancelledByClassScheduleIdAndMemberId(sessionId, memberId)
        .orElseThrow(() -> new DomainException("NOT_BOOKED", "You haven't booked this class. Ask the front desk to add you"));
    if (booking.hasAttended()) {
      return booking;
    }
    booking.checkIn(GymTime.now(gym));
    return bookingRepository.save(booking);
  }

  /**
   * Settles the sessions that are over: whoever was checked in attended, the rest didn't come. A
   * session where nobody was checked in is left alone, since that gym doesn't take attendance.
   *
   * @return how many bookings were settled
   */
  public int closeFinishedSessions() {
    LocalDateTime from = GymTime.earliestNow(Optional.empty()).minus(CLOSES_WITHIN);
    LocalDateTime to = GymTime.latestNow(Optional.empty()).minus(CLOSES_AFTER);
    int settled = 0;
    for (ClassSchedule session : scheduleRepository.findWithOpenAttendanceEndingBetween(from, to)) {
      LocalDateTime now = GymTime.earliestNow(organisationApi.findGym(session.getGymId()));
      LocalDateTime end = session.getEndTime();
      if (!end.isAfter(now.minus(CLOSES_AFTER)) && end.isAfter(now.minus(CLOSES_WITHIN))) {
        settled += bookingRepository.settleAttendance(session.getId());
      }
    }
    return settled;
  }

  private void requireOpen(ClassSchedule session, Optional<GymSummary> gym) {
    if (session.isCancelled()) {
      throw new DomainException("SCHEDULE_NOT_AVAILABLE", "This class was cancelled");
    }
    if (GymTime.latestNow(gym).isBefore(session.checkInOpensAt())) {
      throw new DomainException("CHECK_IN_NOT_OPEN", "Check-in opens at " + session.checkInOpensAt().format(TIME)
          + ", " + ClassSchedule.CHECK_IN_OPENS_BEFORE.toMinutes() + " minutes before the class");
    }
    if (!session.getEndTime().isAfter(GymTime.earliestNow(gym))) {
      throw new DomainException("SCHEDULE_ENDED", "This class is over");
    }
  }

  private ClassSchedule requireSession(UUID id) {
    return scheduleRepository.findById(id)
        .orElseThrow(() -> new ResourceNotFoundException("ClassSchedule", id.toString()));
  }
}
