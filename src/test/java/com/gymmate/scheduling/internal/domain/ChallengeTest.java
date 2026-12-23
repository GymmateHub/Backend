package com.gymmate.scheduling.internal.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("A challenge")
class ChallengeTest {

  private static final LocalDate START = LocalDate.of(2026, 12, 1);
  private static final LocalDate END = LocalDate.of(2026, 12, 31);

  private final Challenge challenge = Challenge.builder().targetClasses(3).startDate(START).endDate(END).build();

  @Test
  @DisplayName("is active on its first and last day, and not outside them")
  void statusAtTheEdges() {
    assertThat(on(START.minusDays(1))).isEqualTo(ChallengeStatus.UPCOMING);
    assertThat(on(START)).isEqualTo(ChallengeStatus.ACTIVE);
    assertThat(on(END)).isEqualTo(ChallengeStatus.ACTIVE);
    assertThat(on(END.plusDays(1))).isEqualTo(ChallengeStatus.ENDED);
  }

  @Test
  @DisplayName("is active while the gym's date, when unknown, may be within it")
  void statusWhenTheDateIsUnknown() {
    assertThat(challenge.statusOn(START.minusDays(1), START)).isEqualTo(ChallengeStatus.ACTIVE);
    assertThat(challenge.statusOn(END, END.plusDays(1))).isEqualTo(ChallengeStatus.ACTIVE);
  }

  @Test
  @DisplayName("is complete at the target and beyond")
  void completion() {
    assertThat(challenge.isCompletedWith(2)).isFalse();
    assertThat(challenge.isCompletedWith(3)).isTrue();
    assertThat(challenge.isCompletedWith(4)).isTrue();
  }

  private ChallengeStatus on(LocalDate date) {
    return challenge.statusOn(date, date);
  }
}
