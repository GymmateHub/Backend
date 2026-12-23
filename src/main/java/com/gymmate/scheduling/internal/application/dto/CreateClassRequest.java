package com.gymmate.scheduling.internal.application.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.gymmate.shared.exception.DomainException;
import java.math.BigDecimal;
import java.util.UUID;

public record CreateClassRequest(
    UUID gymId,
    String categoryId,
    String name,
    String description,
    @JsonAlias({"defaultDuration", "duration"})
    Integer durationMinutes,
    @JsonAlias({"defaultCapacity"})
    Integer capacity,
    BigDecimal price,
    Integer creditsRequired
) {

  /** The category id the request names: null for none (blank, "general" or "all"). Anything else must be an id. */
  public UUID getParsedCategoryId() {
    if (categoryId == null || categoryId.isBlank() || "general".equalsIgnoreCase(categoryId) || "all".equalsIgnoreCase(categoryId)) {
      return null;
    }
    try {
      return UUID.fromString(categoryId.trim());
    } catch (IllegalArgumentException e) {
      throw new DomainException("INVALID_CATEGORY", "Category must be one of the gym's categories");
    }
  }

  /** False when the request leaves the category out; an update then keeps the class's current one. */
  public boolean mentionsCategory() {
    return categoryId != null;
  }
}
