package com.gymmate.scheduling.internal.application.port;

import com.gymmate.shared.application.port.DomainRepository;
import com.gymmate.scheduling.internal.domain.ClassSchedule;
import com.gymmate.shared.constants.ClassScheduleStatus;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Repository interface for ClassSchedule domain entity.
 */
public interface ClassScheduleRepository extends DomainRepository<ClassSchedule, UUID> {

  List<ClassSchedule> findByGymId(UUID gymId);

  /** Whichever gym they are at: check who may see them first. */
  List<ClassSchedule> findByIds(Collection<UUID> ids);

  List<ClassSchedule> findByClassId(UUID classId);

  List<ClassSchedule> findByTrainerId(UUID trainerId);

  /** The trainer's sessions at any gym that start at or after {@code from}, oldest first. */
  List<ClassSchedule> findByTrainerIdStartingFrom(UUID trainerId, LocalDateTime from);

  List<ClassSchedule> findByGymIdAndDateRange(UUID gymId, LocalDateTime start, LocalDateTime end);

  List<ClassSchedule> findAvailableSchedules(UUID gymId, LocalDateTime start, LocalDateTime end);

  /**
   * The trainer's scheduled sessions, at any gym, that overlap the given time. Until the
   * transaction ends, no other one can check or change this trainer's sessions this way.
   */
  List<UUID> lockTrainerAndFindOverlaps(UUID trainerId, LocalDateTime startTime, LocalDateTime endTime);

  /** Gives a scheduled session without a trainer to this one; false when it already has one. */
  boolean assignTrainerIfFree(UUID id, UUID trainerId);

  /** Takes the session off this trainer; false when it isn't theirs. */
  boolean removeTrainer(UUID id, UUID trainerId);

  boolean hasAreaConflict(UUID areaId, LocalDateTime startTime, LocalDateTime endTime);

  List<ClassSchedule> findByGymIdAndStatus(UUID gymId, ClassScheduleStatus status);

  long countByGymIdAndStartTimeBetween(UUID gymId, LocalDateTime startTime, LocalDateTime endTime);

  /**
   * Sessions at any gym that ended in this time, weren't cancelled, had someone checked in, and
   * still have bookings nobody settled.
   */
  List<ClassSchedule> findWithOpenAttendanceEndingBetween(LocalDateTime from, LocalDateTime to);

  int incrementBookedCountIfCapacityAvailable(UUID id, int capacity);

  int decrementBookedCount(UUID id);
}

