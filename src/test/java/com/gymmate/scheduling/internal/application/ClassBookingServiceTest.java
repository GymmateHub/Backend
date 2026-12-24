package com.gymmate.scheduling.internal.application;

import com.gymmate.scheduling.internal.domain.ClassBooking;
import com.gymmate.scheduling.internal.domain.ClassSchedule;
import com.gymmate.scheduling.internal.domain.GymClass;
import com.gymmate.scheduling.internal.application.port.ClassBookingRepository;
import com.gymmate.scheduling.internal.application.port.ClassScheduleRepository;
import com.gymmate.scheduling.internal.application.port.GymClassRepository;
import com.gymmate.membership.internal.domain.MemberMembership;
import com.gymmate.membership.internal.application.port.MemberMembershipRepository;
import com.gymmate.membership.internal.application.port.MemberInvoiceRepository;
import com.gymmate.membership.internal.application.MembershipApiService;
import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.organisation.api.dto.GymSummary;
import com.gymmate.shared.constants.BookingStatus;
import com.gymmate.shared.exception.DomainException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClassBookingServiceTest {

  private ClassBookingRepository bookingRepository;
  private ClassScheduleRepository scheduleRepository;
  private GymClassRepository classRepository;
  private MemberMembershipRepository membershipRepository;
  private OrganisationApi organisationApi;
  private ClassBookingService bookingService;

  @BeforeEach
  void setUp() {
    bookingRepository = mock(ClassBookingRepository.class);
    scheduleRepository = mock(ClassScheduleRepository.class);
    classRepository = mock(GymClassRepository.class);
    membershipRepository = mock(MemberMembershipRepository.class);
    organisationApi = mock(OrganisationApi.class);
    bookingService = new ClassBookingService(bookingRepository, scheduleRepository, classRepository,
        new MembershipApiService(membershipRepository, mock(MemberInvoiceRepository.class), org.mockito.Mockito.mock(com.gymmate.membership.internal.application.port.MembershipPlanRepository.class)), organisationApi);
  }

  @Test
  void createBooking_confirmedWhenSpaceAndDeductsCredit() {
    UUID gymId = UUID.randomUUID();
    UUID memberId = UUID.randomUUID();
    UUID scheduleId = UUID.randomUUID();
    UUID classId = UUID.randomUUID();

    ClassSchedule schedule = ClassSchedule.builder().classId(classId).startTime(LocalDateTime.now().plusDays(1)).endTime(LocalDateTime.now().plusDays(1).plusHours(1)).build();
    schedule.setId(scheduleId);
    schedule.setOrganisationId(gymId);
    when(scheduleRepository.findById(scheduleId)).thenReturn(Optional.of(schedule));
    when(bookingRepository.existsUncancelledByClassScheduleIdAndMemberId(scheduleId, memberId)).thenReturn(false);

    GymClass gymClass = GymClass.builder().capacity(2).build();
    gymClass.setId(classId);
    when(classRepository.findById(classId)).thenReturn(Optional.of(gymClass));
    when(scheduleRepository.incrementBookedCountIfCapacityAvailable(scheduleId, 2)).thenReturn(1);

    MemberMembership membership = MemberMembership.builder().classCreditsRemaining(3).build();
    membership.setId(UUID.randomUUID());
    when(membershipRepository.findActiveMembershipByMemberId(memberId)).thenReturn(Optional.of(membership));

    when(bookingRepository.save(any(ClassBooking.class))).thenAnswer(inv -> inv.getArgument(0));

    ClassBooking booking = bookingService.createBooking(gymId, memberId, scheduleId, "notes", false);

    assertEquals(BookingStatus.CONFIRMED, booking.getStatus());
    assertEquals(1, booking.getCreditsUsed());
    verify(membershipRepository).save(membership);
    verify(bookingRepository).save(any(ClassBooking.class));
  }

  @Test
  void createBooking_refusedWhenFull() {
    UUID gymId = UUID.randomUUID();
    UUID memberId = UUID.randomUUID();
    UUID scheduleId = UUID.randomUUID();
    UUID classId = UUID.randomUUID();

    ClassSchedule schedule = ClassSchedule.builder().classId(classId).startTime(LocalDateTime.now().plusDays(2)).build();
    schedule.setId(scheduleId);
    schedule.setOrganisationId(gymId);
    when(scheduleRepository.findById(scheduleId)).thenReturn(Optional.of(schedule));
    when(bookingRepository.existsUncancelledByClassScheduleIdAndMemberId(scheduleId, memberId)).thenReturn(false);

    GymClass gymClass = GymClass.builder().capacity(1).build();
    gymClass.setId(classId);
    when(classRepository.findById(classId)).thenReturn(Optional.of(gymClass));
    // Schedule is already at capacity: the conditional update finds no row to update.
    when(scheduleRepository.incrementBookedCountIfCapacityAvailable(scheduleId, 1)).thenReturn(0);

    DomainException refused = assertThrows(DomainException.class,
        () -> bookingService.createBooking(gymId, memberId, scheduleId, null, false));

    assertEquals("CLASS_FULL", refused.getErrorCode());
    verify(bookingRepository, never()).save(any(ClassBooking.class));
  }

  @Test
  void cancelBooking_freesTheSeat() {
    UUID bookingId = UUID.randomUUID();
    UUID scheduleId = UUID.randomUUID();
    ClassBooking booking = ClassBooking.builder().classScheduleId(scheduleId).status(BookingStatus.CONFIRMED).build();
    booking.setId(bookingId);
    when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(booking));

    ClassBooking cancelled = bookingService.cancelBooking(bookingId, "reason");

    assertEquals(BookingStatus.CANCELLED, cancelled.getStatus());
    verify(bookingRepository).save(booking);
    verify(scheduleRepository).decrementBookedCount(scheduleId);
  }

  @Test
  void createBooking_closesWhenTheSessionStarts_inTheGymsOwnTime() {
    UUID gymId = UUID.randomUUID();
    ZoneId lagos = ZoneId.of("Africa/Lagos");
    gymIn(gymId, "Africa/Lagos");

    UUID started = session(LocalDateTime.now(lagos).minusMinutes(5));
    assertEquals("SCHEDULE_STARTED", refusal(gymId, started));

    UUID coming = session(LocalDateTime.now(lagos).plusMinutes(5));
    assertEquals(BookingStatus.CONFIRMED,
        bookingService.createBooking(gymId, UUID.randomUUID(), coming, null, false).getStatus());
  }

  @Test
  void createBooking_withoutAKnownTimeZone_neverClosesEarly() {
    // 14:00 in New York is 19:00 UTC: a class there at 18:00 is still to come.
    LocalDateTime laterTodayInNewYork = LocalDateTime.now(ZoneId.of("America/New_York")).plusMinutes(30);
    for (String zone : new String[] {"UTC", null, "", "Not/AZone"}) {
      UUID gymId = UUID.randomUUID();
      gymIn(gymId, zone);
      assertEquals(BookingStatus.CONFIRMED, bookingService
          .createBooking(gymId, UUID.randomUUID(), session(laterTodayInNewYork), null, false).getStatus());
      assertEquals("SCHEDULE_STARTED", refusal(gymId, session(LocalDateTime.now(ZoneOffset.UTC).minusDays(1))));
    }
  }

  private void gymIn(UUID gymId, String zone) {
    when(organisationApi.findGym(gymId)).thenReturn(Optional.of(new GymSummary(gymId, null, "Gym", null, null, null,
        zone, null, null, true, null, null, null, null, null)));
  }

  /** A session of an class with free seats. */
  private UUID session(LocalDateTime start) {
    UUID id = UUID.randomUUID();
    ClassSchedule schedule = ClassSchedule.builder().classId(UUID.randomUUID()).capacityOverride(5)
        .startTime(start).endTime(start.plusHours(1)).build();
    schedule.setId(id);
    when(scheduleRepository.findById(id)).thenReturn(Optional.of(schedule));
    when(scheduleRepository.incrementBookedCountIfCapacityAvailable(id, 5)).thenReturn(1);
    when(bookingRepository.save(any(ClassBooking.class))).thenAnswer(inv -> inv.getArgument(0));
    return id;
  }

  private String refusal(UUID gymId, UUID scheduleId) {
    return assertThrows(DomainException.class,
        () -> bookingService.createBooking(gymId, UUID.randomUUID(), scheduleId, null, false)).getErrorCode();
  }

  @Test
  void checkIn_onlyConfirmed() {
    UUID bookingId = UUID.randomUUID();
    ClassBooking booking = ClassBooking.builder().status(BookingStatus.CONFIRMED)
        .classScheduleId(session(LocalDateTime.now().plusMinutes(10))).build();
    booking.setId(bookingId);
    when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(booking));
    when(bookingRepository.save(any(ClassBooking.class))).thenAnswer(inv -> inv.getArgument(0));

    ClassBooking checkedIn = bookingService.checkIn(bookingId);
    assertNotNull(checkedIn.getCheckedInAt());
    assertEquals(BookingStatus.CONFIRMED, checkedIn.getStatus());
  }

  @Test
  void checkOut_requiresCheckedIn() {
    UUID bookingId = UUID.randomUUID();
    ClassBooking booking = ClassBooking.builder().status(BookingStatus.CONFIRMED)
        .classScheduleId(session(LocalDateTime.now().plusMinutes(10))).build();
    booking.setId(bookingId);
    when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(booking));

    // not checked in
    assertThrows(DomainException.class, () -> bookingService.checkOut(bookingId));

    // simulate checked in
    booking.setCheckedInAt(LocalDateTime.now());
    when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(booking));
    when(bookingRepository.save(any(ClassBooking.class))).thenAnswer(inv -> inv.getArgument(0));

    ClassBooking out = bookingService.checkOut(bookingId);
    assertNotNull(out.getCheckedOutAt());
    assertEquals(BookingStatus.COMPLETED, out.getStatus());
  }
}
