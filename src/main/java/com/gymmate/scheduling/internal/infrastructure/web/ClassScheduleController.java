package com.gymmate.scheduling.internal.infrastructure.web;

import com.gymmate.scheduling.internal.application.mapper.ClassScheduleMapper;
import com.gymmate.scheduling.internal.application.dto.CheckInCodesResponse;
import com.gymmate.scheduling.internal.application.dto.CreateScheduleRequest;
import com.gymmate.scheduling.internal.application.dto.ScheduleResponse;
import com.gymmate.scheduling.internal.application.ClassAttendanceService;
import com.gymmate.scheduling.internal.application.ClassScheduleService;
import com.gymmate.scheduling.internal.domain.ClassSchedule;
import com.gymmate.shared.dto.ApiResponse;
import com.gymmate.shared.multitenancy.TenantContext;
import com.gymmate.shared.security.CurrentUser;
import com.gymmate.shared.security.Permission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/class-schedules")
@RequiredArgsConstructor
@Tag(name = "Schedule", description = "Schedule management operations")
public class ClassScheduleController {
  private final ClassScheduleService scheduleService;
  private final ClassAttendanceService attendanceService;
  private final ClassScheduleMapper mapper;

  @PostMapping

  @PreAuthorize("hasAuthority('classes:manage')")
  public ResponseEntity<ApiResponse<ScheduleResponse>> create(@Valid @RequestBody CreateScheduleRequest req) {
    ClassSchedule s = mapper.toEntity(req);
    UUID effectiveGymId = req.gymId() != null ? req.gymId() : TenantContext.getCurrentGymId();
    if (s.getGymId() == null) {
      s.setGymId(effectiveGymId);
    }
    ClassSchedule created = scheduleService.createSchedule(s);
    return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(mapper.toResponse(created), "Schedule created"));
  }

  @GetMapping("/{id}")

  @PreAuthorize("hasAuthority('classes:view')")
  public ResponseEntity<ApiResponse<ScheduleResponse>> get(@PathVariable UUID id, Authentication caller) {
    ClassSchedule s = scheduleService.getSchedule(id);
    return ResponseEntity.ok(ApiResponse.success(responseFor(caller, s)));
  }

  @GetMapping("/gym/{gymId}")

  @PreAuthorize("hasAuthority('classes:view')")
  public ResponseEntity<ApiResponse<List<ScheduleResponse>>> listByGym(@PathVariable UUID gymId, Authentication caller) {
    List<ClassSchedule> list = scheduleService.listByGym(gymId);
    List<ScheduleResponse> res = list.stream().map(s -> responseFor(caller, s)).collect(Collectors.toList());
    return ResponseEntity.ok(ApiResponse.success(res));
  }

  @GetMapping("/mine")

  @PreAuthorize("hasAuthority('classes:teach')")
  @Operation(summary = "List the sessions I teach", description = "At any gym of the organisation, oldest first. "
      + "from defaults to a week ago, so a late check-in still finds its session")
  public ResponseEntity<ApiResponse<List<ScheduleResponse>>> listMine(@RequestParam(required = false) LocalDate from) {
    LocalDateTime since = (from != null ? from : LocalDate.now().minusWeeks(1)).atStartOfDay();
    List<ScheduleResponse> res = scheduleService.listTaughtBy(CurrentUser.requireUserId(), since).stream()
        .map(mapper::toResponse).toList();
    return ResponseEntity.ok(ApiResponse.success(res));
  }

  @GetMapping("/{id}/check-in-codes")

  @PreAuthorize("hasAuthority('bookings:manage') or @bookingAccess.teachesSession(#id)")
  @Operation(summary = "Codes for the check-in screen", description = "The codes members scan, for the next 15 minutes. "
      + "Available from 30 minutes before the session starts until it ends")
  public ResponseEntity<ApiResponse<CheckInCodesResponse>> checkInCodes(@PathVariable UUID id) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(attendanceService.codes(id)));
  }

  @PostMapping("/{id}/claim")

  @PreAuthorize("hasAuthority('classes:teach')")
  @Operation(summary = "Take a session nobody teaches yet", description = "The first trainer to ask gets it. "
      + "Refused when it clashes with another of theirs or has started")
  public ResponseEntity<ApiResponse<ScheduleResponse>> claim(@PathVariable UUID id) {
    scheduleService.claim(id, CurrentUser.requireUserId());
    return ResponseEntity.ok(ApiResponse.success(mapper.toResponse(scheduleService.getSchedule(id)), "The class is yours"));
  }

  @DeleteMapping("/{id}/claim")

  @PreAuthorize("hasAuthority('classes:teach')")
  @Operation(summary = "Hand back a session I teach", description = "Until 24 hours before it starts")
  public ResponseEntity<ApiResponse<ScheduleResponse>> handBack(@PathVariable UUID id) {
    scheduleService.handBack(id, CurrentUser.requireUserId());
    return ResponseEntity.ok(ApiResponse.success(mapper.toResponse(scheduleService.getSchedule(id)), "Class handed back"));
  }

  @PutMapping("/{id}")

  @PreAuthorize("hasAuthority('classes:manage')")
  public ResponseEntity<ApiResponse<ScheduleResponse>> update(@PathVariable UUID id, @Valid @RequestBody CreateScheduleRequest req) {
    ClassSchedule s = mapper.toEntity(req);
    s.setId(id);
    ClassSchedule updated = scheduleService.updateSchedule(s);
    return ResponseEntity.ok(ApiResponse.success(mapper.toResponse(updated), "Schedule updated"));
  }

  @DeleteMapping("/{id}")

  @PreAuthorize("hasAuthority('classes:manage')")
  public ResponseEntity<ApiResponse<Void>> delete(@PathVariable UUID id) {
    scheduleService.deleteSchedule(id);
    return ResponseEntity.ok(ApiResponse.success(null, "Schedule deleted"));
  }

  /**
   * Members read schedules too (classes:view), so the instructor and admin notes go only to staff:
   * every staff role has bookings:manage or classes:teach, and members don't.
   */
  private ScheduleResponse responseFor(Authentication caller, ClassSchedule schedule) {
    ScheduleResponse response = mapper.toResponse(schedule);
    boolean staff = caller != null && caller.getAuthorities().stream()
        .anyMatch(a -> Permission.BOOKINGS_MANAGE.authority().equals(a.getAuthority())
            || Permission.CLASSES_TEACH.authority().equals(a.getAuthority()));
    return staff ? response : response.withoutStaffNotes();
  }
}
