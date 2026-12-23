package com.gymmate.scheduling.internal.infrastructure.web;

import com.gymmate.scheduling.internal.application.ClassReviewService;
import com.gymmate.scheduling.internal.application.dto.MyReviewResponse;
import com.gymmate.scheduling.internal.application.dto.RatingsResponse;
import com.gymmate.scheduling.internal.application.dto.ReviewCommentPage;
import com.gymmate.scheduling.internal.application.dto.ReviewRequest;
import com.gymmate.scheduling.internal.application.dto.ReviewVisibilityRequest;
import com.gymmate.scheduling.internal.application.dto.StaffReviewPage;
import com.gymmate.shared.dto.ApiResponse;
import com.gymmate.shared.exception.NotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/reviews")
@RequiredArgsConstructor
@Tag(name = "Review", description = "Members' ratings and reviews of the classes they attended")
public class ClassReviewController {

  private final ClassReviewService reviewService;
  private final BookingAccess access;

  @PutMapping("/booking/{bookingId}")
  @PreAuthorize("hasAuthority('self:service')")
  @Operation(summary = "Review a class I attended", description = "Rates the gym, and the trainer when the class had one. Sending it again replaces it")
  public ResponseEntity<ApiResponse<MyReviewResponse>> review(@PathVariable UUID bookingId, @Valid @RequestBody ReviewRequest request) {
    UUID memberId = access.callerMemberId().orElseThrow(() -> new NotFoundException("Member profile not found"));
    return ResponseEntity.ok(ApiResponse.success(reviewService.review(bookingId, memberId, request), "Review saved"));
  }

  @GetMapping("/gym/{gymId}/ratings")
  @PreAuthorize("hasAuthority('classes:view')")
  @Operation(summary = "Average stars of a gym and its organisation's trainers")
  public ResponseEntity<ApiResponse<RatingsResponse>> ratings(@PathVariable UUID gymId) {
    return ResponseEntity.ok(ApiResponse.success(reviewService.ratings(gymId)));
  }

  @GetMapping("/gym/{gymId}")
  @PreAuthorize("hasAuthority('classes:view')")
  @Operation(summary = "Written reviews of a gym", description = "Newest first, 20 a page, first names only. Hidden ones are left out")
  public ResponseEntity<ApiResponse<ReviewCommentPage>> gymComments(@PathVariable UUID gymId,
      @RequestParam(defaultValue = "0") int page) {
    return ResponseEntity.ok(ApiResponse.success(reviewService.gymComments(gymId, page)));
  }

  @GetMapping("/trainer/{trainerId}")
  @PreAuthorize("hasAuthority('classes:view')")
  @Operation(summary = "Written reviews of a trainer", description = "Newest first, 20 a page, first names only. Hidden ones are left out")
  public ResponseEntity<ApiResponse<ReviewCommentPage>> trainerComments(@PathVariable UUID trainerId,
      @RequestParam(defaultValue = "0") int page) {
    return ResponseEntity.ok(ApiResponse.success(reviewService.trainerComments(trainerId, page)));
  }

  @GetMapping("/gym/{gymId}/staff")
  @PreAuthorize("hasAuthority('members:view')")
  @Operation(summary = "All reviews of a gym's classes", description = "Staff only: full names, and hidden comments too. Newest first, 20 a page")
  public ResponseEntity<ApiResponse<StaffReviewPage>> forStaff(@PathVariable UUID gymId,
      @RequestParam(defaultValue = "0") int page) {
    return ResponseEntity.ok(ApiResponse.success(reviewService.forStaff(gymId, page)));
  }

  @PutMapping("/{id}/visibility")
  @PreAuthorize("hasAuthority('staff:manage')")
  @Operation(summary = "Hide a review's comments from members, or show them again", description = "Owners only. The stars count either way")
  public ResponseEntity<ApiResponse<Void>> setVisibility(@PathVariable UUID id, @Valid @RequestBody ReviewVisibilityRequest request) {
    reviewService.setCommentsHidden(id, request.commentsHidden());
    return ResponseEntity.ok(ApiResponse.success(null, request.commentsHidden() ? "Comments hidden" : "Comments shown"));
  }
}
