package com.gymmate.organisation.internal.infrastructure.persistence;

import com.gymmate.shared.constants.GymStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for Gym entity.
 * Provides multi-tenant aware queries.
 */
@Repository
public interface GymJpaRepository extends JpaRepository<GymJpaEntity, UUID> {

    // ========== Organisation-based queries (preferred) ==========
    /**
     * Find all gyms belonging to an organisation.
     */
    List<GymJpaEntity> findByOrganisationId(UUID organisationId);

    /**
     * An organisation's gyms with a status, oldest first (id breaks ties: ids are uuidv7, so
     * time-ordered). The order matters: members who join with the organisation's code are
     * registered at the first active gym, and their sign-in token carries the same gym.
     */
    List<GymJpaEntity> findByOrganisationIdAndStatusOrderByCreatedAtAscIdAsc(UUID organisationId, GymStatus status);

    /**
     * Count gyms in an organisation.
     */
    @Query("SELECT COUNT(g) FROM Gym g WHERE g.organisationId = :organisationId")
    long countByOrganisationId(@Param("organisationId") UUID organisationId);

    /**
     * Count active gyms in an organisation.
     */
    @Query("SELECT COUNT(g) FROM Gym g WHERE g.organisationId = :organisationId AND g.status = :status")
    long countByOrganisationIdAndStatus(@Param("organisationId") UUID organisationId, @Param("status") GymStatus status);

    /**
     * Sum of maxMembers across all gyms in an organisation.
     */
    @Query("SELECT COALESCE(SUM(g.maxMembers), 0) FROM Gym g WHERE g.organisationId = :organisationId")
    Integer sumMaxMembersByOrganisationId(@Param("organisationId") UUID organisationId);

    /**
     * Find gym by slug (globally unique).
     */
    Optional<GymJpaEntity> findBySlug(String slug);

    /**
     * Check if slug exists.
     */
    boolean existsBySlug(String slug);

    // ========== General queries ==========
    List<GymJpaEntity> findByStatus(GymStatus status);

    List<GymJpaEntity> findByOrganisationIdInAndStatusOrderByCreatedAtAscIdAsc(
            Collection<UUID> organisationIds, GymStatus status);
}
