package com.gymmate.scheduling.internal.infrastructure.web;

import com.gymmate.scheduling.internal.application.dto.BookingResponse;
import com.gymmate.scheduling.internal.application.dto.CreateBookingRequest;
import com.gymmate.scheduling.internal.application.ClassBookingCoordinator;
import com.gymmate.scheduling.internal.application.ClassBookingService;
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

  @PostMapping

  @PreAuthorize("hasAnyAuthority('bookings:manage', 'self:service') and @bookingAccess.canAccessMember(#request.memberId()) and @bookingAccess.canAccessGym(#request.gymId())")
  @Operation(summary = "Create booking", description = "Book a class or join waitlist if full")
  public ResponseEntity<ApiResponse<BookingResponse>> createBooking(@Valid @RequestBody CreateBookingRequest request) {
    ClassBooking booking = bookingCoordinator.createBooking(request.gymId(), request.memberId(), request.scheduleId(), request.memberNotes());
    return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(BookingResponse.from(booking), "Booking created"));
  }

  @GetMapping("/{id}")

  @PreAuthorize("hasAnyAuthority('bookings:manage', 'self:service') and @bookingAccess.canAccessBooking(#id)")
  public ResponseEntity<ApiResponse<BookingResponse>> getBooking(@PathVariable UUID id) {
    ClassBooking booking = bookingService.getBooking(id);
    return ResponseEntity.ok(ApiResponse.success(BookingResponse.from(booking)));
  }

  @GetMapping("/member/{memberId}")

  @PreAuthorize("hasAnyAuthority('bookings:manage', 'self:service') and @bookingAccess.canAccessMember(#memberId)")
  public ResponseEntity<ApiResponse<List<BookingResponse>>> getBookingsByMember(@PathVariable UUID memberId) {
    List<ClassBooking> bookings = bookingService.getBookingsByMember(memberId);
    List<BookingResponse> res = bookings.stream().map(BookingResponse::from).collect(Collectors.toList());
    return ResponseEntity.ok(ApiResponse.success(res));
  }

  @GetMapping("/schedule/{scheduleId}")

  @PreAuthorize("hasAuthority('bookings:manage')")
  public ResponseEntity<ApiResponse<List<BookingResponse>>> getBookingsBySchedule(@PathVariable UUID scheduleId) {
    List<ClassBooking> bookings = bookingService.getBookingsBySchedule(scheduleId);
    List<BookingResponse> res = bookings.stream().map(BookingResponse::from).collect(Collectors.toList());
    return ResponseEntity.ok(ApiResponse.success(res));
  }

  @GetMapping("/schedule/{scheduleId}/waitlist")

  @PreAuthorize("hasAuthority('bookings:manage')")
  @Operation(summary = "Get waitlist", description = "Get ordered waitlist for a class schedule")
  public ResponseEntity<ApiResponse<List<BookingResponse>>> getWaitlist(@PathVariable UUID scheduleId) {
    List<ClassBooking> waitlist = bookingService.getWaitlist(scheduleId);
    List<BookingResponse> res = waitlist.stream().map(BookingResponse::from).collect(Collectors.toList());
    return ResponseEntity.ok(ApiResponse.success(res));
  }

  @PutMapping("/{id}/cancel")

  @PreAuthorize("hasAnyAuthority('bookings:manage', 'self:service') and @bookingAccess.canAccessBooking(#id)")
  public ResponseEntity<ApiResponse<BookingResponse>> cancelBooking(@PathVariable UUID id, @RequestParam(required = false) String reason) {
    ClassBooking booking = bookingCoordinator.cancelBooking(id, reason == null ? "Cancelled by user" : reason);
    return ResponseEntity.ok(ApiResponse.success(BookingResponse.from(booking), "Booking cancelled"));
  }

  @PutMapping("/{id}/check-in")

  @PreAuthorize("hasAuthority('bookings:manage')")
  public ResponseEntity<ApiResponse<BookingResponse>> checkIn(@PathVariable UUID id) {
    ClassBooking booking = bookingService.checkIn(id);
    return ResponseEntity.ok(ApiResponse.success(BookingResponse.from(booking), "Checked in"));
  }

  @PutMapping("/{id}/check-out")

  @PreAuthorize("hasAuthority('bookings:manage')")
  public ResponseEntity<ApiResponse<BookingResponse>> checkOut(@PathVariable UUID id) {
    ClassBooking booking = bookingService.checkOut(id);
    return ResponseEntity.ok(ApiResponse.success(BookingResponse.from(booking), "Checked out"));
  }
}
