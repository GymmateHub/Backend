package com.gymmate.organisation.internal.application.port;

import com.gymmate.shared.application.port.DomainRepository;
import com.gymmate.organisation.internal.domain.Gym;
import com.gymmate.shared.constants.GymStatus;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository interface for Gym aggregate.
 * Provides multi-tenant aware operations.
 */
public interface GymRepository extends DomainRepository<Gym, UUID> {

    // ========== Organisation-based queries (preferred) ==========

    /**
     * Find all gyms belonging to an organisation.
     */
    List<Gym> findByOrganisationId(UUID organisationId);

    /**
     * An organisation's gyms with a status, oldest first. Members who join with the organisation's
     * code are registered at the first active gym, and their sign-in token carries the same gym.
     */
    List<Gym> findByOrganisationIdAndStatus(UUID organisationId, GymStatus status);

    /**
     * Count gyms in an organisation.
     */
    long countByOrganisationId(UUID organisationId);

    /**
     * Find gym by slug.
     */
    Optional<Gym> findBySlug(String slug);

    // ========== General queries ==========

    List<Gym> findByStatus(GymStatus status);

    /** Active gyms of these organisations, oldest first. */
    List<Gym> findActiveByOrganisationIds(Collection<UUID> organisationIds);

    long countByOrganisationIdAndStatus(UUID organisationId, GymStatus status);

    Integer sumMaxMembersByOrganisationId(UUID organisationId);

    boolean existsBySlug(String slug);
}
