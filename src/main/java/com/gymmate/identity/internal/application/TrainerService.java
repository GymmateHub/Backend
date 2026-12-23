package com.gymmate.identity.internal.application;

import com.gymmate.identity.internal.application.dto.TeamTrainerResponse;
import com.gymmate.shared.constants.UserRole;
import com.gymmate.shared.constants.UserStatus;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.exception.ResourceNotFoundException;
import com.gymmate.shared.multitenancy.TenantContext;
import com.gymmate.identity.internal.domain.Trainer;
import com.gymmate.identity.internal.domain.TrainerProfile;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.identity.internal.application.port.TrainerRepository;
import com.gymmate.identity.internal.application.port.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Application service for trainer management use cases.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TrainerService {

    /** Members' team list order: first name, then last name (case-insensitive, missing last). */
    private static final Comparator<String> NAME_ORDER =
            Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER);

    private static final Comparator<TeamTrainerResponse> TEAM_ORDER =
            Comparator.comparing(TeamTrainerResponse::firstName, NAME_ORDER)
                    .thenComparing(TeamTrainerResponse::lastName, NAME_ORDER)
                    .thenComparing(TeamTrainerResponse::id);

    private final TrainerRepository trainerRepository;
    private final UserRepository userRepository;

    /**
     * Create a new trainer profile for an existing user.
     */
    @Transactional
    public Trainer createTrainer(UUID userId, String[] specializations, String bio,
                                 BigDecimal hourlyRate, BigDecimal commissionRate,
                                 LocalDate hireDate, String employmentType, UUID homeGymId) {
        // Verify user exists
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId.toString()));

        if (user.getRole() == UserRole.SUPER_ADMIN) {
            throw new DomainException("UNAUTHORIZED_ACCESS", "Cannot assign platform administrator to trainer");
        }
        UUID callerTenant = TenantContext.getCurrentTenantId();
        if (callerTenant != null && (user.getOrganisationId() == null || !callerTenant.equals(user.getOrganisationId()))) {
            throw new DomainException("UNAUTHORIZED_ACCESS", "User does not belong to your organisation");
        }

        // Check if trainer profile already exists
        if (trainerRepository.existsByUserId(userId)) {
            throw new DomainException("TRAINER_ALREADY_EXISTS",
                    "Trainer profile already exists for user: " + userId);
        }

        // Create trainer
        Trainer trainer = Trainer.builder()
                .userId(userId)
                .homeGymId(homeGymId)
                .specializations(specializations)
                .bio(bio)
                .hourlyRate(hourlyRate)
                .commissionRate(commissionRate != null ? commissionRate : BigDecimal.ZERO)
                .hireDate(hireDate != null ? hireDate : LocalDate.now())
                .employmentType(employmentType)
                .acceptingClients(true)
                .certifications("[]")
                .build();

        // Set organisationId from linked user (TenantEntity.prePersist will also attempt via TenantContext)
        if (user.getOrganisationId() != null) {
            trainer.setOrganisationId(user.getOrganisationId());
        }

        return trainerRepository.save(trainer);
    }

    /**
     * Find trainer by ID.
     */
    public Trainer findById(UUID id) {
        return trainerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Trainer", id.toString()));
    }

    /**
     * Find trainer by user ID.
     */
    public Trainer findByUserId(UUID userId) {
        return trainerRepository.findByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Trainer", "userId=" + userId));
    }

    /** The gym that invited the trainer; empty when unknown. */
    public Optional<UUID> findHomeGymId(UUID userId) {
        return trainerRepository.findByUserId(userId).map(Trainer::getHomeGymId);
    }

    /**
     * Update trainer rates.
     */
    @Transactional
    public Trainer updateRate(UUID trainerId, BigDecimal hourlyRate, BigDecimal commissionRate) {
        Trainer trainer = findById(trainerId);
        trainer.updateRate(hourlyRate, commissionRate);
        return trainerRepository.save(trainer);
    }

    /**
     * Update trainer availability.
     */
    @Transactional
    public Trainer updateAvailability(UUID trainerId, String availabilityJson) {
        Trainer trainer = findById(trainerId);
        trainer.updateAvailability(availabilityJson);
        return trainerRepository.save(trainer);
    }

    /**
     * Toggle accepting clients status.
     */
    @Transactional
    public Trainer toggleAcceptingClients(UUID trainerId) {
        Trainer trainer = findById(trainerId);
        trainer.toggleAcceptingClients();
        return trainerRepository.save(trainer);
    }

    /** What members see of one trainer, active or not, by their user account. */
    public TeamTrainerResponse findProfile(UUID userId) {
        return toTeamResponse(findInTenant(userId), findUser(userId));
    }

    /** Replaces the photo, bio, specializations and certifications members see. */
    @Transactional
    public TeamTrainerResponse updateProfile(UUID userId, TrainerProfile profile) {
        Trainer trainer = findInTenant(userId);
        User user = findUser(userId);
        trainer.setBio(profile.bio());
        trainer.setSpecializations(profile.specializations().toArray(String[]::new));
        trainer.setCertifications(TrainerCertifications.toJson(profile.certifications()));
        user.setProfilePhotoUrl(profile.photoUrl());
        return toTeamResponse(trainerRepository.save(trainer), userRepository.save(user));
    }

    /** Another organisation's trainer reads as missing, so ids reveal nothing. */
    private Trainer findInTenant(UUID userId) {
        Trainer trainer = findByUserId(userId);
        UUID tenantId = TenantContext.getCurrentTenantId();
        if (tenantId != null && !tenantId.equals(trainer.getOrganisationId())) {
            throw new ResourceNotFoundException("Trainer", "userId=" + userId);
        }
        return trainer;
    }

    private User findUser(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId.toString()));
    }

    /**
     * Find all trainers accepting clients within the current organisation.
     */
    public List<Trainer> findActiveAndAcceptingClients(UUID organisationId) {
        return trainerRepository.findActiveAndAcceptingClientsByOrganisationId(organisationId);
    }

    /**
     * The organisation's team as members see it: active trainers whose user account is active,
     * sorted by first name then last name, with only the fields in {@link TeamTrainerResponse}.
     * Without an organisation (a platform admin outside one) the team is empty.
     */
    public List<TeamTrainerResponse> findTeam(UUID organisationId) {
        if (organisationId == null) {
            return List.of();
        }
        List<Trainer> trainers = trainerRepository.findActiveByOrganisationId(organisationId);
        Map<UUID, User> users = new HashMap<>();
        for (User user : userRepository.findAllById(trainers.stream().map(Trainer::getUserId).toList())) {
            users.put(user.getId(), user);
        }
        return trainers.stream()
                .filter(trainer -> isActiveColleague(users.get(trainer.getUserId()), organisationId))
                .map(trainer -> toTeamResponse(trainer, users.get(trainer.getUserId())))
                .sorted(TEAM_ORDER)
                .toList();
    }

    private static boolean isActiveColleague(User user, UUID organisationId) {
        return user != null
                && user.getStatus() == UserStatus.ACTIVE
                && organisationId.equals(user.getOrganisationId());
    }

    private static TeamTrainerResponse toTeamResponse(Trainer trainer, User user) {
        List<String> specializations = trainer.getSpecializations() == null
                ? List.of()
                : Arrays.stream(trainer.getSpecializations())
                        .filter(Objects::nonNull)
                        .map(String::strip)
                        .filter(value -> !value.isEmpty())
                        .toList();
        return new TeamTrainerResponse(
                trainer.getId(),
                user.getFirstName(),
                user.getLastName(),
                user.getProfilePhotoUrl(),
                trainer.getBio(),
                specializations,
                TrainerCertifications.displayNames(trainer.getCertifications()),
                trainer.isAcceptingClients());
    }

    /**
     * Find trainers by employment type within the current organisation.
     */
    public List<Trainer> findByEmploymentType(UUID organisationId, String employmentType) {
        return trainerRepository.findByOrganisationIdAndEmploymentType(organisationId, employmentType);
    }

    /**
     * Find all trainers within the current organisation.
     */
    public List<Trainer> findAllByOrganisation(UUID organisationId) {
        return trainerRepository.findByOrganisationId(organisationId);
    }

    /**
     * @deprecated Use {@link #findAllByOrganisation(UUID)} instead.
     */
    @Deprecated
    public List<Trainer> findAll() {
        return trainerRepository.findAll();
    }

    /**
     * @deprecated Use {@link #findActiveAndAcceptingClients(UUID)} instead.
     */
    @Deprecated
    public List<Trainer> findActiveAndAcceptingClients() {
        return trainerRepository.findActiveAndAcceptingClients();
    }

    /**
     * Deactivate trainer.
     */
    @Transactional
    public Trainer deactivate(UUID trainerId) {
        Trainer trainer = findById(trainerId);
        trainer.setActive(false);
        trainer.setAcceptingClients(false);
        return trainerRepository.save(trainer);
    }

    /**
     * Activate trainer.
     */
    @Transactional
    public Trainer activate(UUID trainerId) {
        Trainer trainer = findById(trainerId);
        trainer.setActive(true);
        return trainerRepository.save(trainer);
    }
}
