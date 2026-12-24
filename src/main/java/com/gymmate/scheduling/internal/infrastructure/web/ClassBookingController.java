package com.gymmate.scheduling.internal.infrastructure.web;

import com.gymmate.scheduling.internal.application.dto.BookingResponse;
import com.gymmate.scheduling.internal.application.dto.MemberBookingResponse;
import com.gymmate.scheduling.internal.application.dto.CheckInRequest;
import com.gymmate.scheduling.internal.application.dto.CreateBookingRequest;
import com.gymmate.scheduling.internal.application.ClassAttendanceService;
import com.gymmate.scheduling.internal.application.ClassBookingCoordinator;
import com.gymmate.scheduling.internal.application.ClassBookingService;
import com.gymmate.scheduling.internal.application.ClassReviewService;
import com.gymmate.scheduling.internal.domain.ClassBooking;
import com.gymmate.shared.dto.ApiResponse;
import com.gymmate.shared.exception.DomainException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/bookings")
@RequiredArgsConstructor
@Tag(name = "Booking", description = "Booking management operations")
public class ClassBookingController {

  private final ClassBookingService bookingService;
  private final ClassBookingCoordinator bookingCoordinator;
  private final ClassReviewService reviewService;
  private final ClassAttendanceService attendanceService;
  private final BookingAccess bookingAccess;

  @PostMapping

  @PreAuthorize("(hasAnyAuthority('bookings:manage', 'self:service') or @bookingAccess.teachesSession(#request.scheduleId())) and @bookingAccess.canAccessMember(#request.memberId()) and @bookingAccess.canAccessGym(#request.gymId())")
  @Operation(summary = "Create booking", description = "Book a place in a session. Refused when it is full or has started; "
      + "staff can still book someone until it ends")
  public ResponseEntity<ApiResponse<BookingResponse>> createBooking(@Valid @RequestBody CreateBookingRequest request) {
    ClassBooking booking = bookingCoordinator.createBooking(request.gymId(), request.memberId(), request.scheduleId(),
        request.memberNotes(), bookingAccess.callerIsStaff());
    return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(BookingResponse.from(booking), "Booking created"));
  }

  @GetMapping("/{id}")

  @PreAuthorize("hasAnyAuthority('bookings:manage', 'classes:teach', 'self:service') and @bookingAccess.canAccessBooking(#id)")
  public ResponseEntity<ApiResponse<BookingResponse>> getBooking(@PathVariable UUID id) {
    ClassBooking booking = bookingService.getBooking(id);
    return ResponseEntity.ok(ApiResponse.success(BookingResponse.from(booking)));
  }

  @GetMapping("/member/{memberId}")

  @PreAuthorize("hasAnyAuthority('bookings:manage', 'classes:teach', 'self:service') and @bookingAccess.canAccessMember(#memberId)")
  public ResponseEntity<ApiResponse<List<MemberBookingResponse>>> getBookingsByMember(@PathVariable UUID memberId) {
    return ResponseEntity.ok(ApiResponse.success(reviewService.withReviews(memberId, bookingService.getBookingsByMember(memberId))));
  }

  @GetMapping("/schedule/{scheduleId}")

  @PreAuthorize("hasAnyAuthority('bookings:manage', 'classes:teach')")
  public ResponseEntity<ApiResponse<List<BookingResponse>>> getBookingsBySchedule(@PathVariable UUID scheduleId) {
    List<ClassBooking> bookings = bookingService.getBookingsBySchedule(scheduleId);
    List<BookingResponse> res = bookings.stream().map(BookingResponse::from).collect(Collectors.toList());
    return ResponseEntity.ok(ApiResponse.success(res));
  }

  @PutMapping("/{id}/cancel")

  @PreAuthorize("(hasAnyAuthority('bookings:manage', 'self:service') or @bookingAccess.teachesBooking(#id)) and @bookingAccess.canAccessBooking(#id)")
  public ResponseEntity<ApiResponse<BookingResponse>> cancelBooking(@PathVariable UUID id, @RequestParam(required = false) String reason) {
    ClassBooking booking = bookingCoordinator.cancelBooking(id, reason == null ? "Cancelled by user" : reason);
    return ResponseEntity.ok(ApiResponse.success(BookingResponse.from(booking), "Booking cancelled"));
  }

  @PutMapping("/{id}/check-in")

  @PreAuthorize("hasAuthority('bookings:manage') or @bookingAccess.teachesBooking(#id)")
  public ResponseEntity<ApiResponse<BookingResponse>> checkIn(@PathVariable UUID id) {
    ClassBooking booking = bookingService.checkIn(id);
    return ResponseEntity.ok(ApiResponse.success(BookingResponse.from(booking), "Checked in"));
  }

  @PostMapping("/check-in")

  @PreAuthorize("hasAuthority('self:service')")
  @Operation(summary = "Check myself in", description = "With the code on the session's check-in screen, from 30 minutes "
      + "before it starts until it ends. Needs a booking; repeating it changes nothing")
  public ResponseEntity<ApiResponse<BookingResponse>> checkMyselfIn(@Valid @RequestBody CheckInRequest request) {
    UUID memberId = bookingAccess.callerMemberId()
        .orElseThrow(() -> new DomainException("NO_MEMBER_PROFILE", "Your account has no member profile. Ask the front desk"));
    ClassBooking booking = attendanceService.checkIn(memberId, request.scheduleId(), request.code());
    return ResponseEntity.ok(ApiResponse.success(BookingResponse.from(booking), "Checked in"));
  }

  @PutMapping("/{id}/no-show")

  @PreAuthorize("hasAuthority('bookings:manage') or @bookingAccess.teachesBooking(#id)")
  @Operation(summary = "Mark as not attended", description = "Once the session has started. Checking the member in undoes it")
  public ResponseEntity<ApiResponse<BookingResponse>> markNoShow(@PathVariable UUID id) {
    ClassBooking booking = bookingService.markNoShow(id);
    return ResponseEntity.ok(ApiResponse.success(BookingResponse.from(booking), "Marked as not attended"));
  }

  @PutMapping("/{id}/check-out")

  @PreAuthorize("hasAuthority('bookings:manage') or @bookingAccess.teachesBooking(#id)")
  public ResponseEntity<ApiResponse<BookingResponse>> checkOut(@PathVariable UUID id) {
    ClassBooking booking = bookingService.checkOut(id);
    return ResponseEntity.ok(ApiResponse.success(BookingResponse.from(booking), "Checked out"));
  }
}
