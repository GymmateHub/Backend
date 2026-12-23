package com.gymmate.scheduling.internal.application.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Reviews as members read them: signed with a first name only. */
public record ReviewCommentPage(List<Item> reviews, boolean hasMore) {

  public record Item(UUID id, String firstName, int rating, String comment, LocalDateTime createdAt) {
  }
}
