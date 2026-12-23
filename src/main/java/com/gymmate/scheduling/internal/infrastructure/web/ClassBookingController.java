package com.gymmate.scheduling.internal.infrastructure.web;

import com.gymmate.scheduling.internal.application.dto.BookingResponse;
import com.gymmate.scheduling.internal.application.dto.MemberBookingResponse;
import com.gymmate.scheduling.internal.application.dto.CreateBookingRequest;
import com.gymmate.scheduling.internal.application.ClassBookingCoordinator;
import com.gymmate.scheduling.internal.application.ClassBookingService;
import com.gymmate.scheduling.internal.application.ClassReviewService;
import com.gymmate.scheduling.internal.domain.ClassBooking;
import com.gymmate.shared.dto.ApiResponse;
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

  @PostMapping

  @PreAuthorize("(hasAnyAuthority('bookings:manage', 'self:service') or @bookingAccess.teachesSession(#request.scheduleId())) and @bookingAccess.canAccessMember(#request.memberId()) and @bookingAccess.canAccessGym(#request.gymId())")
  @Operation(summary = "Create booking", description = "Book a place in a session. Refused when it is full or has started")
  public ResponseEntity<ApiResponse<BookingResponse>> createBooking(@Valid @RequestBody CreateBookingRequest request) {
    ClassBooking booking = bookingCoordinator.createBooking(request.gymId(), request.memberId(), request.scheduleId(), request.memberNotes());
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

  @PutMapping("/{id}/check-out")

  @PreAuthorize("hasAuthority('bookings:manage') or @bookingAccess.teachesBooking(#id)")
  public ResponseEntity<ApiResponse<BookingResponse>> checkOut(@PathVariable UUID id) {
    ClassBooking booking = bookingService.checkOut(id);
    return ResponseEntity.ok(ApiResponse.success(BookingResponse.from(booking), "Checked out"));
  }
}
