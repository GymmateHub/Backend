package com.gymmate.scheduling.internal.application.mapper;

import com.gymmate.scheduling.internal.application.dto.ScheduleResponse;
import com.gymmate.scheduling.internal.domain.ClassSchedule;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClassScheduleMapperTest {

  @Test
  void responseCarriesTheBookedCountSoClientsCanShowSpacesLeft() {
    ClassSchedule schedule = ClassSchedule.builder()
        .capacityOverride(16)
        .bookedCount(12)
        .build();

    ScheduleResponse mapped = ClassScheduleMapper.INSTANCE.toResponse(schedule);

    assertThat(mapped.capacityOverride()).isEqualTo(16);
    assertThat(mapped.bookedCount()).isEqualTo(12);
    assertThat(ScheduleResponse.from(schedule).bookedCount()).isEqualTo(12);
  }
}
