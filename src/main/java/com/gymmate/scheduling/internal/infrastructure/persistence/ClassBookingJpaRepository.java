package com.gymmate.scheduling.internal.infrastructure.persistence;

import com.gymmate.shared.constants.BookingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ClassBookingJpaRepository extends JpaRepository<ClassBookingJpaEntity, UUID> {

    List<ClassBookingJpaEntity> findByMemberId(UUID memberId);

    // Native, so a session's bookings show whichever gym the caller is signed in to: check the session first.
    @Query(nativeQuery = true, value = "SELECT * FROM class_bookings WHERE class_schedule_id = :scheduleId ORDER BY booking_date, id")
    List<ClassBookingJpaEntity> findByClassScheduleId(@Param("scheduleId") UUID classScheduleId);

    @Query("SELECT cb FROM ClassBooking cb WHERE cb.gymId = :gymId")
    List<ClassBookingJpaEntity> findByGymId(@Param("gymId") UUID gymId);

    @Query("SELECT cb FROM ClassBooking cb WHERE cb.gymId = :gymId AND cb.status = :status ORDER BY cb.bookingDate DESC")
    List<ClassBookingJpaEntity> findByGymIdAndStatus(@Param("gymId") UUID gymId, @Param("status") BookingStatus status);

    Optional<ClassBookingJpaEntity> findByClassScheduleIdAndMemberId(UUID classScheduleId, UUID memberId);

    long countByClassScheduleId(UUID classScheduleId);

    @Query("SELECT COUNT(cb) FROM ClassBooking cb WHERE cb.classScheduleId = :scheduleId AND cb.status = 'CONFIRMED'")
    long countConfirmedByScheduleId(@Param("scheduleId") UUID scheduleId);

    @Query("SELECT cb FROM ClassBooking cb JOIN ClassSchedule cs ON cb.classScheduleId = cs.id WHERE cb.memberId = :memberId AND cs.startTime >= :fromDate AND cb.status = 'CONFIRMED' ORDER BY cs.startTime")
    List<ClassBookingJpaEntity> findUpcomingByMemberId(@Param("memberId") UUID memberId, @Param("fromDate") LocalDateTime fromDate);

    @Query(nativeQuery = true, value = "SELECT COUNT(*) > 0 FROM class_bookings WHERE class_schedule_id = :scheduleId AND member_id = :memberId AND status <> 'CANCELLED'")
    boolean existsUncancelledByClassScheduleIdAndMemberId(@Param("scheduleId") UUID scheduleId, @Param("memberId") UUID memberId);

    // Native: a booking stores the gym of whoever made it, which may not be the one in the member's token.
    @Query(nativeQuery = true, value = """
            SELECT * FROM class_bookings
             WHERE class_schedule_id = :scheduleId AND member_id = :memberId AND status <> 'CANCELLED'
             ORDER BY booking_date DESC, id DESC LIMIT 1
            """)
    Optional<ClassBookingJpaEntity> findUncancelledByClassScheduleIdAndMemberId(@Param("scheduleId") UUID scheduleId, @Param("memberId") UUID memberId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE class_bookings
               SET status = CASE WHEN checked_in_at IS NULL THEN 'NO_SHOW' ELSE 'COMPLETED' END,
                   version = version + 1, updated_at = CURRENT_TIMESTAMP
             WHERE class_schedule_id = :scheduleId AND status = 'CONFIRMED'
               AND EXISTS (SELECT 1 FROM class_bookings came
                            WHERE came.class_schedule_id = :scheduleId AND came.checked_in_at IS NOT NULL
                              AND came.status IN ('CONFIRMED', 'COMPLETED'))
            """)
    int settleAttendance(@Param("scheduleId") UUID scheduleId);

    // ===== Analytics Queries =====
    @Query("SELECT COUNT(cb) FROM ClassBooking cb WHERE cb.gymId = :gymId AND cb.bookingDate BETWEEN :startDate AND :endDate")
    long countByGymIdAndDateRange(@Param("gymId") UUID gymId, @Param("startDate") LocalDateTime startDate, @Param("endDate") LocalDateTime endDate);

    @Query("SELECT COUNT(cb) FROM ClassBooking cb WHERE cb.gymId = :gymId AND cb.status = :status AND cb.bookingDate BETWEEN :startDate AND :endDate")
    long countByGymIdAndStatusAndDateRange(@Param("gymId") UUID gymId, @Param("status") BookingStatus status, @Param("startDate") LocalDateTime startDate, @Param("endDate") LocalDateTime endDate);

    // Filtered on the booking's own gym, like the other reports here, not through the class's category.
    @Query("SELECT gc.name, COUNT(cb) FROM ClassBooking cb JOIN ClassSchedule cs ON cb.classScheduleId = cs.id JOIN GymClass gc ON cs.classId = gc.id WHERE cb.gymId = :gymId AND cb.bookingDate BETWEEN :startDate AND :endDate GROUP BY gc.name ORDER BY COUNT(cb) DESC")
    List<Object[]> countBookingsByClassForGym(@Param("gymId") UUID gymId, @Param("startDate") LocalDateTime startDate, @Param("endDate") LocalDateTime endDate);

    // HQL's own date functions: FUNCTION('DAYOFWEEK') and FUNCTION('HOUR') called SQL functions Postgres
    // doesn't have, so these reports always failed. "day of week" counts 1 (Sunday) to 7 on every database.
    @Query("SELECT extract(day of week from cb.bookingDate), COUNT(cb) FROM ClassBooking cb WHERE cb.gymId = :gymId AND cb.bookingDate BETWEEN :startDate AND :endDate GROUP BY extract(day of week from cb.bookingDate)")
    List<Object[]> countBookingsByDayOfWeek(@Param("gymId") UUID gymId, @Param("startDate") LocalDateTime startDate, @Param("endDate") LocalDateTime endDate);

    @Query("SELECT hour(cs.startTime), COUNT(cb) FROM ClassBooking cb JOIN ClassSchedule cs ON cb.classScheduleId = cs.id WHERE cb.gymId = :gymId AND cb.bookingDate BETWEEN :startDate AND :endDate GROUP BY hour(cs.startTime)")
    List<Object[]> countBookingsByTimeSlot(@Param("gymId") UUID gymId, @Param("startDate") LocalDateTime startDate, @Param("endDate") LocalDateTime endDate);
}
