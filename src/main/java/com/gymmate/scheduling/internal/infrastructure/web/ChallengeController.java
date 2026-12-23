package com.gymmate.scheduling.internal.infrastructure.web;

import com.gymmate.scheduling.internal.application.ChallengeService;
import com.gymmate.scheduling.internal.application.dto.ChallengeProgressResponse;
import com.gymmate.scheduling.internal.application.dto.ChallengeRequest;
import com.gymmate.scheduling.internal.application.dto.ChallengeResponse;
import com.gymmate.shared.dto.ApiResponse;
import com.gymmate.shared.exception.NotFoundException;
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

@RestController
@RequestMapping("/api/challenges")
@RequiredArgsConstructor
@Tag(name = "Challenge", description = "Fitness challenges a gym sets and its members join")
public class ChallengeController {

  private final ChallengeService challengeService;
  private final BookingAccess access;

  @PostMapping("/gym/{gymId}")
  @PreAuthorize("hasAuthority('challenges:manage')")
  @Operation(summary = "Create challenge", description = "Members complete it by attending targetClasses of the gym's classes between the two dates")
  public ResponseEntity<ApiResponse<ChallengeResponse>> create(@PathVariable UUID gymId, @Valid @RequestBody ChallengeRequest request) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(ApiResponse.success(challengeService.create(gymId, request), "Challenge created"));
  }

  @GetMapping("/gym/{gymId}")
  @PreAuthorize("hasAuthority('classes:view')")
  @Operation(summary = "List a gym's challenges", description = "Upcoming, active and ended. For a member, myProgress is set on the ones they joined")
  public ResponseEntity<ApiResponse<List<ChallengeResponse>>> listByGym(@PathVariable UUID gymId) {
    return ResponseEntity.ok(ApiResponse.success(challengeService.listByGym(gymId, access.callerMemberId().orElse(null))));
  }

  @GetMapping("/mine")
  @PreAuthorize("hasAuthority('self:service')")
  @Operation(summary = "List the challenges I joined")
  public ResponseEntity<ApiResponse<List<ChallengeResponse>>> listMine() {
    return ResponseEntity.ok(ApiResponse.success(challengeService.listJoined(requireMemberId())));
  }

  @GetMapping("/{id}")
  @PreAuthorize("hasAuthority('classes:view')")
  public ResponseEntity<ApiResponse<ChallengeResponse>> get(@PathVariable UUID id) {
    return ResponseEntity.ok(ApiResponse.success(challengeService.get(id, access.callerMemberId().orElse(null))));
  }

  @GetMapping("/{id}/participants")
  @PreAuthorize("hasAnyAuthority('bookings:manage', 'challenges:manage')")
  @Operation(summary = "List who joined, with their progress", description = "Staff only. Most classes attended first")
  public ResponseEntity<ApiResponse<List<ChallengeProgressResponse>>> participants(@PathVariable UUID id) {
    return ResponseEntity.ok(ApiResponse.success(challengeService.participants(id)));
  }

  @PutMapping("/{id}")
  @PreAuthorize("hasAuthority('challenges:manage')")
  @Operation(summary = "Update challenge", description = "To end one early, set its end date")
  public ResponseEntity<ApiResponse<ChallengeResponse>> update(@PathVariable UUID id, @Valid @RequestBody ChallengeRequest request) {
    return ResponseEntity.ok(ApiResponse.success(challengeService.update(id, request), "Challenge updated"));
  }

  @DeleteMapping("/{id}")
  @PreAuthorize("hasAuthority('challenges:manage')")
  @Operation(summary = "Delete challenge", description = "Removes it for everyone who joined; bookings and check-ins stay")
  public ResponseEntity<ApiResponse<Void>> delete(@PathVariable UUID id) {
    challengeService.delete(id);
    return ResponseEntity.ok(ApiResponse.success(null, "Challenge deleted"));
  }

  @PostMapping("/{id}/join")
  @PreAuthorize("hasAuthority('self:service')")
  @Operation(summary = "Join a challenge", description = "Until it ends. Joining again changes nothing")
  public ResponseEntity<ApiResponse<ChallengeResponse>> join(@PathVariable UUID id) {
    return ResponseEntity.ok(ApiResponse.success(challengeService.join(id, requireMemberId()), "Challenge joined"));
  }

  @DeleteMapping("/{id}/join")
  @PreAuthorize("hasAuthority('self:service')")
  @Operation(summary = "Leave a challenge")
  public ResponseEntity<ApiResponse<ChallengeResponse>> leave(@PathVariable UUID id) {
    return ResponseEntity.ok(ApiResponse.success(challengeService.leave(id, requireMemberId()), "Challenge left"));
  }

  private UUID requireMemberId() {
    return access.callerMemberId().orElseThrow(() -> new NotFoundException("Member profile not found"));
  }
}
