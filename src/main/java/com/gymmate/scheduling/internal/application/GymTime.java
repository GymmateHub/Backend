package com.gymmate.scheduling.internal.application;

import com.gymmate.organisation.api.dto.GymSummary;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * The gym's wall-clock time, which is what session times are stored in. UTC is what a gym has
 * when nobody set its time zone, so it counts as unknown: the time there is then only known to
 * lie between {@link #earliestNow} and {@link #latestNow}.
 */
final class GymTime {

  private static final ZoneId EARLIEST_ZONE = ZoneOffset.ofHours(-12);
  private static final ZoneId LATEST_ZONE = ZoneOffset.ofHours(14);

  private GymTime() {
  }

  /** Once this has passed a moment, the moment has passed at the gym: nothing closes too early. */
  static LocalDateTime earliestNow(Optional<GymSummary> gym) {
    return LocalDateTime.now(zone(gym).orElse(EARLIEST_ZONE));
  }

  /** Until this reaches a moment, the moment hasn't come at the gym: nothing opens too late. */
  static LocalDateTime latestNow(Optional<GymSummary> gym) {
    return LocalDateTime.now(zone(gym).orElse(LATEST_ZONE));
  }

  /** The time to write down for something that happens now; the server's when the gym's isn't known. */
  static LocalDateTime now(Optional<GymSummary> gym) {
    return zone(gym).map(LocalDateTime::now).orElseGet(LocalDateTime::now);
  }

  private static Optional<ZoneId> zone(Optional<GymSummary> gym) {
    return gym.map(GymSummary::timezone)
        .filter(zone -> !zone.isBlank() && !"UTC".equalsIgnoreCase(zone))
        .flatMap(GymTime::parse);
  }

  private static Optional<ZoneId> parse(String id) {
    try {
      return Optional.of(ZoneId.of(id));
    } catch (DateTimeException e) {
      return Optional.empty();
    }
  }
}
