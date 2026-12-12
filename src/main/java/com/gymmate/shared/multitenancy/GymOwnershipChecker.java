package com.gymmate.shared.multitenancy;

import java.util.UUID;

/**
 * Shared SPI allowing multi-tenancy filters and guards in {@code shared} to verify
 * that a gym belongs to an organisation without creating a direct dependency on the
 * {@code organisation} module.
 */
public interface GymOwnershipChecker {

    /**
     * Returns {@code true} if the gym exists and belongs to {@code organisationId}.
     */
    boolean belongsToOrganisation(UUID gymId, UUID organisationId);
}
