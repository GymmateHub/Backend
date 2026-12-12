package com.gymmate.organisation.internal.infrastructure.persistence;

import com.gymmate.organisation.internal.application.port.GymRepository;
import com.gymmate.shared.multitenancy.GymOwnershipChecker;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Organisation-backed implementation of {@link GymOwnershipChecker}.
 */
@Component
@RequiredArgsConstructor
class OrganisationGymOwnershipChecker implements GymOwnershipChecker {

    private final GymRepository gymRepository;

    @Override
    @Transactional(readOnly = true)
    public boolean belongsToOrganisation(UUID gymId, UUID organisationId) {
        if (gymId == null || organisationId == null) {
            return false;
        }
        return gymRepository.findById(gymId)
                .map(gym -> organisationId.equals(gym.getOrganisationId()))
                .orElse(false);
    }
}
