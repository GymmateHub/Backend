package com.gymmate.organisation.internal.application;

import com.gymmate.organisation.internal.application.dto.GymAnalyticsResponse;
import com.gymmate.organisation.internal.domain.Gym;
import com.gymmate.organisation.internal.application.port.GymRepository;
import com.gymmate.shared.constants.GymStatus;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.exception.ResourceNotFoundException;

import com.gymmate.shared.constants.MemberStatus;
import com.gymmate.identity.api.UserQueryPort;

import com.gymmate.organisation.api.spi.MembershipRevenueSource;
import com.gymmate.organisation.api.spi.PlatformInvoiceRevenueSource;
import com.gymmate.shared.constants.UserRole;
import com.gymmate.shared.multitenancy.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Application service for gym registration and management use cases.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class GymService {

    private final GymRepository gymRepository;
    private final OrganisationLimitService organisationLimitService;
    private final UserQueryPort userQueryPort;
    private final MembershipRevenueSource membershipRevenueSource;
    private final PlatformInvoiceRevenueSource platformInvoiceRevenueSource;

    /**
     * Register a new gym with the system.
     */
    @Transactional
    public Gym registerGym(com.gymmate.organisation.internal.application.dto.GymRegistrationRequest request,
            UUID ownerId) {
        // Validate that the owner exists and has the correct role
        UserQueryPort.UserOwnerSummary owner = userQueryPort.findOwnerSummaryById(ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("User", ownerId.toString()));

        if (owner.role() != UserRole.ADMIN && owner.role() != UserRole.SUPER_ADMIN
                && owner.role() != UserRole.GYM_OWNER) {
            throw new DomainException("INVALID_OWNER",
                    "Only users with GYM_OWNER, ADMIN or SUPER_ADMIN role can register gyms");
        }

        if (!owner.active()) {
            throw new DomainException("INACTIVE_OWNER",
                    "Owner account must be active to register a gym");
        }

        if (owner.organisationId() == null) {
            throw new DomainException("NO_ORGANISATION",
                    "Owner must be associated with an organisation to register a gym");
        }

        // Same location limit as creating a gym from the dashboard.
        organisationLimitService.checkCanCreateGym(owner.organisationId());

        // Create gym with required fields
        Gym gym = new Gym(request.name(), request.description(), request.contactEmail(),
                request.contactPhone(), ownerId);

        // Set organisation ID from owner
        gym.setOrganisationId(owner.organisationId());

        // Set optional fields
        if (request.website() != null) {
            gym.setWebsite(request.website());
        }
        if (request.logoUrl() != null) {
            gym.setLogoUrl(request.logoUrl());
        }
        if (request.timezone() != null) {
            gym.setTimezone(request.timezone());
        }
        if (request.currency() != null) {
            gym.setCurrency(request.currency());
        }
        if (request.maxMembers() != null) {
            gym.setMaxMembers(request.maxMembers());
        }

        // Set address if provided
        if (request.street() != null || request.city() != null || request.state() != null ||
                request.postalCode() != null || request.country() != null) {
            gym.updateAddress(request.street(), request.city(), request.state(),
                    request.country(), request.postalCode());
        }

        // Save and return
        return gymRepository.save(gym);
    }

    /**
     * Find a gym by ID.
     */
    public Gym getGymById(UUID id) {
        return gymRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Gym", id.toString()));
    }

    /**
     * Update gym address.
     */
    @Transactional
    public Gym updateGymAddress(UUID id, String street, String city, String state,
            String postalCode, String country) {
        Gym gym = getGymById(id);
        gym.updateAddress(street, city, state, country, postalCode);
        return gymRepository.save(gym);
    }

    /**
     * Update gym details with all fields including address.
     */
    @Transactional
    public Gym updateGymDetails(UUID id, com.gymmate.organisation.internal.application.dto.GymUpdateRequest request) {
        Gym gym = getGymById(id);

        // Update basic details
        gym.updateDetails(request.name(), request.description(), request.contactEmail(),
                request.contactPhone(), request.website());

        // Update address if provided
        if (request.street() != null || request.city() != null || request.state() != null ||
                request.postalCode() != null || request.country() != null) {
            gym.updateAddress(request.street(), request.city(), request.state(),
                    request.country(), request.postalCode());
        }

        // Update other fields
        if (request.logoUrl() != null) {
            gym.setLogoUrl(request.logoUrl());
        }
        if (request.timezone() != null) {
            gym.setTimezone(request.timezone());
        }
        if (request.currency() != null) {
            gym.setCurrency(request.currency());
        }
        if (request.maxMembers() != null) {
            gym.setMaxMembers(request.maxMembers());
        }

        return gymRepository.save(gym);
    }

    // ========== Organisation-based queries (preferred) ==========

    /**
     * Find all gyms belonging to an organisation.
     */
    public List<Gym> getGymsByOrganisation(UUID organisationId) {
        return gymRepository.findByOrganisationId(organisationId);
    }

    /**
     * Find all active gyms belonging to an organisation.
     */
    public List<Gym> getActiveGymsByOrganisation(UUID organisationId) {
        return gymRepository.findByOrganisationIdAndStatus(organisationId, GymStatus.ACTIVE);
    }

    /**
     * Count gyms in an organisation.
     */
    public long countGymsByOrganisation(UUID organisationId) {
        return gymRepository.countByOrganisationId(organisationId);
    }

    /**
     * Activate a gym.
     */
    /**
     * Save a gym entity directly (for use by OrganisationController).
     */
    @Transactional
    public Gym saveGym(Gym gym) {
        return gymRepository.save(gym);
    }

    @Transactional
    public Gym activateGym(UUID id) {
        Gym gym = getGymById(id);
        gym.activate();
        return gymRepository.save(gym);
    }

    /**
     * Deactivate a gym.
     */
    @Transactional
    public Gym deactivateGym(UUID id) {
        Gym gym = getGymById(id);
        gym.deactivate();
        return gymRepository.save(gym);
    }

    /**
     * Suspend a gym.
     */
    @Transactional
    public Gym suspendGym(UUID id) {
        Gym gym = getGymById(id);
        gym.suspend();
        return gymRepository.save(gym);
    }

    /**
     * Delete a gym.
     */
    @Transactional
    public void deleteGym(UUID id) {
        if (!gymRepository.existsById(id)) {
            throw new ResourceNotFoundException("Gym", id.toString());
        }
        gymRepository.deleteById(id);
    }

    /**
     * Find all active gyms.
     */
    public List<Gym> findActiveGyms() {
        return gymRepository.findByStatus(GymStatus.ACTIVE);
    }

    /**
     * Find gyms by city.
     */
    public List<Gym> findByCity(String city) {
        return gymRepository.findByAddressCity(city);
    }

    /**
     * Find all gyms.
     */
    public List<Gym> findAll() {
        return gymRepository.findAll();
    }

    /**
     * Update gym subscription plan and expiry.
     */
    @Transactional
    public Gym updateSubscription(UUID id, String plan, LocalDateTime expiresAt) {
        Gym gym = getGymById(id);
        gym.updateSubscription(plan, expiresAt);
        return gymRepository.save(gym);
    }

    /**
     * Complete gym onboarding process.
     */
    @Transactional
    public Gym completeOnboarding(UUID id) {
        Gym gym = getGymById(id);
        gym.completeOnboarding();
        return gymRepository.save(gym);
    }

    /**
     * Check if gym subscription is expired.
     */
    public boolean isSubscriptionExpired(UUID id) {
        Gym gym = getGymById(id);
        return gym.isSubscriptionExpired();
    }

    /**
     * Update gym business settings.
     */
    @Transactional
    public Gym updateBusinessSettings(UUID id, String timezone, String currency, String businessHours) {
        Gym gym = getGymById(id);
        if (timezone != null) {
            gym.setTimezone(timezone);
        }
        if (currency != null) {
            gym.setCurrency(currency);
        }
        if (businessHours != null) {
            gym.setBusinessHours(businessHours);
        }
        return gymRepository.save(gym);
    }

    /**
     * Update gym features.
     */
    @Transactional
    public Gym updateFeatures(UUID id, String featuresEnabled) {
        Gym gym = getGymById(id);
        gym.setFeaturesEnabled(featuresEnabled);
        return gymRepository.save(gym);
    }

    /**
     * Update gym max members limit.
     */
    @Transactional
    public Gym updateMaxMembers(UUID id, Integer maxMembers) {
        Gym gym = getGymById(id);
        gym.setMaxMembers(maxMembers);
        return gymRepository.save(gym);
    }

    /**
     * Update gym logo.
     */
    @Transactional
    public Gym updateLogo(UUID id, String logoUrl) {
        Gym gym = getGymById(id);
        gym.setLogoUrl(logoUrl);
        return gymRepository.save(gym);
    }

    /**
     * Replace the gym's photo gallery. The gym must be visible to the caller's organisation
     * (another organisation's gym is not found), like every other gym write.
     */
    @Transactional
    public Gym updateGallery(UUID id, List<String> galleryUrls) {
        Gym gym = getGymById(id);
        gym.replaceGallery(galleryUrls);
        return gymRepository.save(gym);
    }

    /**
     * Replace the facilities the gym lists for members. Same visibility rule as
     * {@link #updateGallery}.
     */
    @Transactional
    public Gym updateFacilities(UUID id, List<String> facilities) {
        Gym gym = getGymById(id);
        gym.replaceFacilities(facilities);
        return gymRepository.save(gym);
    }

    /**
     * Update gym website.
     */
    @Transactional
    public Gym updateWebsite(UUID id, String website) {
        Gym gym = getGymById(id);
        gym.setWebsite(website);
        return gymRepository.save(gym);
    }

    /**
     * Get analytics for all gyms owned by a specific user.
     * This is a SaaS multi-tenant method that aggregates data across all gyms owned
     * by the user.
     */
    public GymAnalyticsResponse getOwnerAnalytics(UUID ownerId) {
        UUID organisationId = resolveOrganisationId(ownerId);
        if (organisationId == null) {
            throw new DomainException("NO_ORGANISATION", "User is not associated with an organisation");
        }
        List<Gym> ownedGyms = gymRepository.findByOrganisationId(organisationId);

        // Calculate total gyms
        int totalGyms = ownedGyms.size();

        // Calculate active locations (gyms with ACTIVE status)
        long activeLocations = ownedGyms.stream()
                .filter(gym -> gym.getStatus() == GymStatus.ACTIVE)
                .count();

        // Calculate total capacity across all gyms
        int totalCapacity = ownedGyms.stream()
                .mapToInt(gym -> gym.getMaxMembers() != null ? gym.getMaxMembers() : 0)
                .sum();

        // Calculate total members, staff, and trainers across all gyms
        int totalMembers = 0;
        int totalActiveMembers = 0;
        int totalStaff = 0;
        int totalTrainers = 0;

        for (Gym gym : ownedGyms) {
            // Count members from members table (not users table)
            totalMembers += (int) userQueryPort.countMembersByGymId(gym.getId());
            totalActiveMembers += (int) userQueryPort.countActiveMembersByGymId(gym.getId(), MemberStatus.ACTIVE);

            // Staff and trainers are in the organisation, not specific to a gym
            // For now, count them from the organisation
        }

        // Count staff and trainers at organisation level
        totalStaff = (int) userQueryPort.countUsersByOrganisationAndRole(
                organisationId, UserRole.STAFF);
        totalTrainers = (int) userQueryPort.countUsersByOrganisationAndRole(
                organisationId, UserRole.TRAINER);

        // Calculate average utilization across all gyms
        double avgUtilization = 0.0;
        if (totalCapacity > 0) {
            avgUtilization = (totalMembers * 100.0) / totalCapacity;
        }

        // Calculate total revenue this month from member payments across all gyms
        LocalDateTime monthStart = LocalDateTime.now().withDayOfMonth(1).withHour(0).withMinute(0).withSecond(0)
                .withNano(0);
        LocalDateTime monthEnd = monthStart.plusMonths(1);
        BigDecimal totalRevenue = BigDecimal.ZERO;
        for (Gym gym : ownedGyms) {
            totalRevenue = totalRevenue.add(membershipRevenueSource.sumPaidAmountByGymIdAndPeriod(
                    gym.getId(), monthStart, monthEnd));
        }
        // Add platform subscription invoice revenue for the organisation
        totalRevenue = totalRevenue.add(platformInvoiceRevenueSource.sumPaidAmountByOrganisationIdAndPeriod(
                organisationId, monthStart, monthEnd));

        return new GymAnalyticsResponse(
                null,
                null,
                totalGyms,
                totalCapacity,
                (int) activeLocations,
                Math.round(avgUtilization * 100.0) / 100.0, // Round to 2 decimal places
                totalRevenue,
                totalMembers,
                totalActiveMembers,
                totalStaff,
                totalTrainers,
                null,
                null,
                null);
    }

    /**
     * Get analytics for a specific gym owned by a user.
     * Validates that the gym belongs to the owner before returning analytics.
     */
    public GymAnalyticsResponse getGymAnalytics(UUID gymId, UUID ownerId) {
        // Get gym and verify ownership through organisation
        Gym gym = getGymById(gymId);

        UUID organisationId = resolveOrganisationId(ownerId);
        if (organisationId == null || !gym.getOrganisationId().equals(organisationId)) {
            throw new DomainException("ACCESS_DENIED",
                    "You do not have permission to view analytics for this gym");
        }

        // Calculate gym-specific metrics
        long currentMembers = userQueryPort.countMembersByGymId(gymId);
        long activeMembers = userQueryPort.countActiveMembersByGymId(gymId, MemberStatus.ACTIVE);

        // Staff and trainers are organisation-level, not gym-specific
        long staff = 0;
        long trainers = 0;
        if (gym.getOrganisationId() != null) {
            staff = userQueryPort.countUsersByOrganisationAndRole(gym.getOrganisationId(), UserRole.STAFF);
            trainers = userQueryPort.countUsersByOrganisationAndRole(gym.getOrganisationId(), UserRole.TRAINER);
        }

        int maxMembers = gym.getMaxMembers() != null ? gym.getMaxMembers() : 0;
        double utilization = 0.0;
        if (maxMembers > 0) {
            utilization = (currentMembers * 100.0) / maxMembers;
        }

        // Calculate revenue for this gym this month from member payments
        LocalDateTime monthStart = LocalDateTime.now().withDayOfMonth(1).withHour(0).withMinute(0).withSecond(0)
                .withNano(0);
        LocalDateTime monthEnd = monthStart.plusMonths(1);
        BigDecimal gymRevenue = membershipRevenueSource.sumPaidAmountByGymIdAndPeriod(gymId, monthStart, monthEnd);

        return new GymAnalyticsResponse(
                gymId,
                gym.getName(),
                1,
                maxMembers,
                gym.getStatus() == GymStatus.ACTIVE ? 1 : 0,
                Math.round(utilization * 100.0) / 100.0,
                gymRevenue,
                (int) currentMembers,
                (int) activeMembers,
                (int) staff,
                (int) trainers,
                (int) currentMembers,
                maxMembers,
                Math.round(utilization * 100.0) / 100.0);
    }

    private UUID resolveOrganisationId(UUID ownerId) {
        UUID tenantId = TenantContext.getCurrentTenantId();
        if (tenantId != null) {
            return tenantId;
        }
        UserQueryPort.UserOwnerSummary owner = userQueryPort.findOwnerSummaryById(ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("User", ownerId.toString()));
        return owner.organisationId();
    }
}
