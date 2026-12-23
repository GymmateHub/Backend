package com.gymmate.scheduling.internal.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The queries are native, so Hibernate's tenant and gym filters don't apply to them: callers check
 * the gym, trainer or member first. The gym filter would be wrong here, since a member's token names
 * the organisation's default gym, not the gym they went to.
 */
@Repository
public interface ClassReviewJpaRepository extends JpaRepository<ClassReviewJpaEntity, UUID> {

    @Query(nativeQuery = true, value = "SELECT * FROM class_reviews WHERE booking_id = :bookingId")
    Optional<ClassReviewJpaEntity> findByBookingId(@Param("bookingId") UUID bookingId);

    @Query(nativeQuery = true, value = "SELECT * FROM class_reviews WHERE member_id = :memberId")
    List<ClassReviewJpaEntity> findByMemberId(@Param("memberId") UUID memberId);

    @Query(nativeQuery = true, value = """
            SELECT gym_id AS id, CAST(ROUND(AVG(gym_rating), 1) AS double precision) AS average, COUNT(*) AS ratings
              FROM class_reviews WHERE gym_id = :gymId GROUP BY gym_id
            """)
    Optional<SummaryRow> summariseGym(@Param("gymId") UUID gymId);

    @Query(nativeQuery = true, value = """
            SELECT trainer_id AS id, CAST(ROUND(AVG(trainer_rating), 1) AS double precision) AS average, COUNT(*) AS ratings
              FROM class_reviews
             WHERE organisation_id = :organisationId AND trainer_id IS NOT NULL
             GROUP BY trainer_id
            """)
    List<SummaryRow> summariseTrainers(@Param("organisationId") UUID organisationId);

    @Query(nativeQuery = true, value = """
            SELECT id, member_id AS memberId, gym_rating AS rating, gym_comment AS comment, created_at AS createdAt
              FROM class_reviews
             WHERE gym_id = :gymId AND gym_comment IS NOT NULL AND NOT comments_hidden
             ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset
            """)
    List<CommentRow> findGymComments(@Param("gymId") UUID gymId, @Param("limit") int limit, @Param("offset") long offset);

    @Query(nativeQuery = true, value = """
            SELECT id, member_id AS memberId, trainer_rating AS rating, trainer_comment AS comment, created_at AS createdAt
              FROM class_reviews
             WHERE trainer_id = :trainerId AND trainer_comment IS NOT NULL AND NOT comments_hidden
             ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset
            """)
    List<CommentRow> findTrainerComments(@Param("trainerId") UUID trainerId, @Param("limit") int limit, @Param("offset") long offset);

    @Query(nativeQuery = true, value = """
            SELECT * FROM class_reviews WHERE gym_id = :gymId
             ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset
            """)
    List<ClassReviewJpaEntity> findByGymId(@Param("gymId") UUID gymId, @Param("limit") int limit, @Param("offset") long offset);

    @Query(nativeQuery = true, value = """
            SELECT b.id AS bookingId, c.name AS className, s.start_time AS startTime
              FROM class_bookings b
              JOIN class_schedules s ON s.id = b.class_schedule_id
              JOIN classes c ON c.id = s.class_id
             WHERE b.id IN (:bookingIds)
            """)
    List<ClassRow> findClasses(@Param("bookingIds") Collection<UUID> bookingIds);

    interface SummaryRow {
        UUID getId();

        double getAverage();

        long getRatings();
    }

    interface CommentRow {
        UUID getId();

        UUID getMemberId();

        int getRating();

        String getComment();

        LocalDateTime getCreatedAt();
    }

    interface ClassRow {
        UUID getBookingId();

        String getClassName();

        LocalDateTime getStartTime();
    }
}
