package com.gymmate.scheduling.internal.application.mapper;

import com.gymmate.scheduling.internal.application.dto.CreateScheduleRequest;
import com.gymmate.scheduling.internal.application.dto.ScheduleResponse;
import com.gymmate.scheduling.internal.domain.ClassSchedule;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Mappings;
import org.mapstruct.factory.Mappers;

@Mapper(componentModel = "spring")
public interface ClassScheduleMapper {
  ClassScheduleMapper INSTANCE = Mappers.getMapper(ClassScheduleMapper.class);

  @Mappings({
    @Mapping(target = "id", source = "id"),
    @Mapping(target = "gymId", source = "gymId"),
    @Mapping(target = "classId", source = "classId"),
    @Mapping(target = "trainerId", source = "trainerId"),
    @Mapping(target = "areaId", source = "areaId"),
    @Mapping(target = "startTime", source = "startTime"),
    @Mapping(target = "endTime", source = "endTime"),
    @Mapping(target = "capacityOverride", source = "capacityOverride"),
    @Mapping(target = "bookedCount", source = "bookedCount"),
    @Mapping(target = "priceOverride", source = "priceOverride"),
    @Mapping(target = "status", expression = "java(entity.getStatus()==null?null:entity.getStatus().name())"),
    @Mapping(target = "cancellationReason", source = "cancellationReason"),
    @Mapping(target = "checkInOpensAt", expression = "java(entity.checkInOpensAt())"),
    @Mapping(target = "instructorNotes", source = "instructorNotes"),
    @Mapping(target = "adminNotes", source = "adminNotes")
  })
  ScheduleResponse toResponse(ClassSchedule entity);

  @Mapping(target = "status", ignore = true)
  @Mapping(target = "cancellationReason", ignore = true)
  @Mapping(target = "instructorNotes", ignore = true)
  @Mapping(target = "adminNotes", ignore = true)
  @Mapping(target = "bookedCount", ignore = true)
  ClassSchedule toEntity(CreateScheduleRequest dto);
}
