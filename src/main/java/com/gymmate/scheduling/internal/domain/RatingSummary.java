package com.gymmate.scheduling.internal.domain;

/** @param average stars, to one decimal; 0 when nobody has rated yet */
public record RatingSummary(double average, long count) {
  public static final RatingSummary NONE = new RatingSummary(0, 0);
}
