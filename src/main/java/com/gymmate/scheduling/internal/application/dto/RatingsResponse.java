package com.gymmate.scheduling.internal.application.dto;

import com.gymmate.scheduling.internal.domain.RatingSummary;

import java.util.List;
import java.util.UUID;

/** @param trainers the organisation's trainers that have been rated, over all its gyms */
public record RatingsResponse(RatingSummary gym, List<TrainerRating> trainers) {

  public record TrainerRating(UUID trainerId, double average, long count) {
  }
}
