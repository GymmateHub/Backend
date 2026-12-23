package com.gymmate.scheduling.internal.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * The queries are native, so Hibernate's tenant and gym filters don't apply to them: callers check
 * the organisation of the gym, challenge or member first. The gym filter would be wrong here, since
 * a member's token names the organisation's default gym, not the gym that runs the challenge.
 */
@Repository
public interface ChallengeJpaRepository extends JpaRepository<ChallengeJpaEntity, UUID> {

    /**
     * Attended means checked in and not cancelled or marked a no-show since. The session has to be the
     * challenge's gym's, and start within the challenge's dates (both are the gym's wall-clock time).
     * The gym is read from the session, because a booking stores the gym of whoever made it.
     */
    String PROGRESS = """
            SELECT p.challenge_id AS challengeId, p.member_id AS memberId, p.joined_at AS joinedAt,
                   (SELECT COUNT(DISTINCT s.id)
                      FROM class_bookings b
                      JOIN class_schedules s ON s.id = b.class_schedule_id
                     WHERE b.member_id = p.member_id
                       AND b.checked_in_at IS NOT NULL
                       AND b.status NOT IN ('CANCELLED', 'NO_SHOW')
                       AND s.gym_id = c.gym_id
                       AND s.start_time >= c.start_date
                       AND s.start_time < c.end_date + 1) AS classesAttended
              FROM challenge_participants p
              JOIN challenges c ON c.id = p.challenge_id
            """;

    @Query(nativeQuery = true, value = "SELECT * FROM challenges WHERE gym_id = :gymId ORDER BY start_date DESC, id DESC")
    List<ChallengeJpaEntity> findByGymId(@Param("gymId") UUID gymId);

    @Query(nativeQuery = true, value = """
            SELECT c.* FROM challenges c JOIN challenge_participants p ON p.challenge_id = c.id
             WHERE p.member_id = :memberId ORDER BY c.start_date DESC, c.id DESC
            """)
    List<ChallengeJpaEntity> findByParticipant(@Param("memberId") UUID memberId);

    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO challenge_participants (challenge_id, member_id, joined_at) VALUES (:challengeId, :memberId, :joinedAt)
            ON CONFLICT DO NOTHING
            """)
    void addParticipant(@Param("challengeId") UUID challengeId, @Param("memberId") UUID memberId,
            @Param("joinedAt") LocalDateTime joinedAt);

    @Modifying
    @Query(nativeQuery = true, value = "DELETE FROM challenge_participants WHERE challenge_id = :challengeId AND member_id = :memberId")
    void removeParticipant(@Param("challengeId") UUID challengeId, @Param("memberId") UUID memberId);

    @Query(nativeQuery = true, value = """
            SELECT challenge_id AS challengeId, COUNT(*) AS participants
              FROM challenge_participants WHERE challenge_id IN (:challengeIds) GROUP BY challenge_id
            """)
    List<ParticipantCountRow> countParticipants(@Param("challengeIds") Collection<UUID> challengeIds);

    @Query(nativeQuery = true, value = PROGRESS + " WHERE p.challenge_id = :challengeId ORDER BY classesAttended DESC, p.joined_at, p.member_id")
    List<ProgressRow> findProgressByChallenge(@Param("challengeId") UUID challengeId);

    @Query(nativeQuery = true, value = PROGRESS + " WHERE p.member_id = :memberId")
    List<ProgressRow> findProgressByMember(@Param("memberId") UUID memberId);

    interface ParticipantCountRow {
        UUID getChallengeId();

        long getParticipants();
    }

    interface ProgressRow {
        UUID getChallengeId();

        UUID getMemberId();

        LocalDateTime getJoinedAt();

        long getClassesAttended();
    }
}
