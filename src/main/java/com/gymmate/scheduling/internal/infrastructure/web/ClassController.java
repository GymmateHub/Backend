package com.gymmate.scheduling.internal.infrastructure.web;

import com.gymmate.scheduling.internal.application.dto.ClassResponse;
import com.gymmate.scheduling.internal.application.dto.CreateClassRequest;
import com.gymmate.scheduling.internal.application.mapper.GymClassMapper;
import com.gymmate.scheduling.internal.application.GymClassService;
import com.gymmate.scheduling.internal.domain.GymClass;
import com.gymmate.shared.dto.ApiResponse;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.multitenancy.TenantContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/classes")
@RequiredArgsConstructor
@Tag(name = "Class", description = "Class management operations")
public class ClassController {
  private final GymClassService classService;
  private final GymClassMapper mapper;

  @PostMapping

  @PreAuthorize("hasAuthority('classes:manage')")
  public ResponseEntity<ApiResponse<ClassResponse>> createClass(@Valid @RequestBody CreateClassRequest req) {
    GymClass gc = mapper.toEntity(req);
    UUID effectiveGymId = req.gymId() != null ? req.gymId() : TenantContext.getCurrentGymId();
    if (effectiveGymId == null) {
      throw new DomainException("GYM_REQUIRED", "Gym ID is required to create a class");
    }
    gc.setGymId(effectiveGymId);
    GymClass created = classService.createClass(gc, effectiveGymId);
    return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(mapper.toResponse(created), "Class created"));
  }

  @GetMapping

  @PreAuthorize("hasAuthority('classes:view')")
  public ResponseEntity<ApiResponse<List<ClassResponse>>> listClasses(@RequestParam(required = false) UUID gymId) {
    UUID effectiveGymId = gymId != null ? gymId : TenantContext.getCurrentGymId();
    if (effectiveGymId == null) {
      return ResponseEntity.ok(ApiResponse.success(List.of()));
    }
    List<GymClass> list = classService.listByGym(effectiveGymId);
    List<ClassResponse> res = list.stream().map(mapper::toResponse).collect(Collectors.toList());
    return ResponseEntity.ok(ApiResponse.success(res));
  }

  @GetMapping("/{id}")

  @PreAuthorize("hasAuthority('classes:view')")
  public ResponseEntity<ApiResponse<ClassResponse>> getClass(@PathVariable UUID id) {
    GymClass gc = classService.getClass(id);
    return ResponseEntity.ok(ApiResponse.success(mapper.toResponse(gc)));
  }

  @GetMapping("/gym/{gymId}")

  @PreAuthorize("hasAuthority('classes:view')")
  public ResponseEntity<ApiResponse<List<ClassResponse>>> listByGym(@PathVariable UUID gymId) {
    List<GymClass> list = classService.listByGym(gymId);
    List<ClassResponse> res = list.stream().map(mapper::toResponse).collect(Collectors.toList());
    return ResponseEntity.ok(ApiResponse.success(res));
  }

  @PutMapping("/{id}")

  @PreAuthorize("hasAuthority('classes:manage')")
  public ResponseEntity<ApiResponse<ClassResponse>> updateClass(@PathVariable UUID id, @Valid @RequestBody CreateClassRequest req) {
    GymClass gc = classService.getClass(id);
    gc.updateDetails(req.name(), req.description(), req.durationMinutes());
    gc.updatePricing(req.price(), req.creditsRequired());
    gc.updateCapacity(req.capacity());
    // Leaving categoryId out keeps the category; blank or "general" removes it.
    if (req.mentionsCategory()) {
      gc.setCategoryId(req.getParsedCategoryId());
    }
    GymClass updated = classService.updateClass(gc);
    return ResponseEntity.ok(ApiResponse.success(mapper.toResponse(updated), "Class updated"));
  }

  @DeleteMapping("/{id}")

  @PreAuthorize("hasAuthority('classes:manage')")
  public ResponseEntity<ApiResponse<Void>> deleteClass(@PathVariable UUID id) {
    classService.deleteClass(id);
    return ResponseEntity.ok(ApiResponse.success(null, "Class deleted"));
  }
}
