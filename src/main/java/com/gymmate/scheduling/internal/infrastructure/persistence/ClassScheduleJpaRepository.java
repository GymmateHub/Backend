package com.gymmate.scheduling.internal.infrastructure.persistence;

import com.gymmate.shared.constants.ClassScheduleStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface ClassScheduleJpaRepository extends JpaRepository<ClassScheduleJpaEntity, UUID> {

    // Each schedule stores its gym. These finders used to reach it through the class's category, which
    // hid every session of a class with no category, or with a category that isn't the gym's.
    // Native, so it isn't limited to the gym in the caller's token: check the gym's organisation first.
    @Query(nativeQuery = true, value = "SELECT * FROM class_schedules WHERE gym_id = :gymId ORDER BY start_time")
    List<ClassScheduleJpaEntity> findByGymId(@Param("gymId") UUID gymId);

    List<ClassScheduleJpaEntity> findByClassId(UUID classId);

    List<ClassScheduleJpaEntity> findByTrainerId(UUID trainerId);

    @Query("SELECT cs FROM ClassSchedule cs WHERE cs.gymId = :gymId AND cs.startTime >= :start AND cs.endTime <= :end ORDER BY cs.startTime")
    List<ClassScheduleJpaEntity> findByGymIdAndDateRange(@Param("gymId") UUID gymId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT cs FROM ClassSchedule cs WHERE cs.gymId = :gymId AND cs.startTime >= :start AND cs.endTime <= :end AND cs.status = 'SCHEDULED' ORDER BY cs.startTime")
    List<ClassScheduleJpaEntity> findAvailableSchedules(@Param("gymId") UUID gymId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT cs FROM ClassSchedule cs WHERE cs.gymId = :gymId AND cs.status = :status ORDER BY cs.startTime")
    List<ClassScheduleJpaEntity> findByGymIdAndStatus(@Param("gymId") UUID gymId, @Param("status") ClassScheduleStatus status);

    // Native, so the gym filter doesn't hide a trainer's sessions at the organisation's other gyms.
    @Query(nativeQuery = true, value = "SELECT * FROM class_schedules WHERE trainer_id = :trainerId AND start_time >= :from ORDER BY start_time, id")
    List<ClassScheduleJpaEntity> findByTrainerIdStartingFrom(@Param("trainerId") UUID trainerId, @Param("from") LocalDateTime from);

    @Query(nativeQuery = true, value = """
            SELECT id FROM class_schedules
             WHERE trainer_id = :trainerId AND status = 'SCHEDULED' AND start_time < :endTime AND end_time > :startTime
            """)
    List<UUID> findTrainerOverlaps(@Param("trainerId") UUID trainerId, @Param("startTime") LocalDateTime startTime, @Param("endTime") LocalDateTime endTime);

    /** Held until the transaction ends, so two overlapping sessions can't both be given to a trainer at once. */
    @Query(nativeQuery = true, value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended('trainer-sessions:' || :trainerId, 0)) AS TEXT)")
    String lockTrainer(@Param("trainerId") String trainerId);

    // Cleared, so reading the session again in this request shows its new trainer.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(nativeQuery = true, value = "UPDATE class_schedules SET trainer_id = :trainerId, updated_at = CURRENT_TIMESTAMP WHERE id = :id AND trainer_id IS NULL AND status = 'SCHEDULED'")
    int assignTrainerIfFree(@Param("id") UUID id, @Param("trainerId") UUID trainerId);

    // Cleared, so reading the session again in this request shows its new trainer.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(nativeQuery = true, value = "UPDATE class_schedules SET trainer_id = NULL, updated_at = CURRENT_TIMESTAMP WHERE id = :id AND trainer_id = :trainerId")
    int removeTrainer(@Param("id") UUID id, @Param("trainerId") UUID trainerId);

    @Query("SELECT COUNT(cs) > 0 FROM ClassSchedule cs WHERE cs.areaId = :areaId AND cs.status = 'SCHEDULED' AND ((cs.startTime < :endTime AND cs.endTime > :startTime))")
    boolean hasAreaConflict(@Param("areaId") UUID areaId, @Param("startTime") LocalDateTime startTime, @Param("endTime") LocalDateTime endTime);

    @Query("SELECT COUNT(cs) FROM ClassSchedule cs WHERE cs.gymId = :gymId AND cs.startTime BETWEEN :startTime AND :endTime")
    long countByGymIdAndStartTimeBetween(@Param("gymId") UUID gymId, @Param("startTime") LocalDateTime startTime, @Param("endTime") LocalDateTime endTime);

    /**
     * Atomically claims one seat: increments bookedCount only if it is still below the
     * given (already-resolved) effective capacity. Returns the number of rows updated —
     * 0 means the seat was not available (the session is full).
     * The DB trigger (V13 migration) is the backstop if this invariant is ever bypassed.
     * Native, like the release below: the gym filter made every session of another gym look full.
     */
    @Modifying
    @Query(nativeQuery = true, value = "UPDATE class_schedules SET booked_count = booked_count + 1 WHERE id = :id AND booked_count < :capacity")
    int incrementBookedCountIfCapacityAvailable(@Param("id") UUID id, @Param("capacity") int capacity);

    /**
     * Releases one seat (cancellation), floored at zero.
     */
    @Modifying
    @Query(nativeQuery = true, value = "UPDATE class_schedules SET booked_count = GREATEST(booked_count - 1, 0) WHERE id = :id")
    int decrementBookedCount(@Param("id") UUID id);

    @Query(nativeQuery = true, value = """
            SELECT s.* FROM class_schedules s
             WHERE s.end_time BETWEEN :from AND :to AND s.status <> 'CANCELLED'
               AND EXISTS (SELECT 1 FROM class_bookings b WHERE b.class_schedule_id = s.id AND b.status = 'CONFIRMED')
               AND EXISTS (SELECT 1 FROM class_bookings b WHERE b.class_schedule_id = s.id
                              AND b.checked_in_at IS NOT NULL AND b.status IN ('CONFIRMED', 'COMPLETED'))
            """)
    List<ClassScheduleJpaEntity> findWithOpenAttendanceEndingBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    // Native, so sessions at every gym of the organisation are found.
    @Query(nativeQuery = true, value = "SELECT * FROM class_schedules WHERE id IN (:ids)")
    List<ClassScheduleJpaEntity> findByIds(@Param("ids") Collection<UUID> ids);
}
