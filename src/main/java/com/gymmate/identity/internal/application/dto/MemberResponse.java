package com.gymmate.identity.internal.application.dto;

import com.gymmate.identity.internal.domain.Member;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.shared.constants.MemberStatus;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * DTO for member responses.
 */
public record MemberResponse(
    UUID id,
    UUID userId,
    UUID gymId,
    UUID organisationId,
    String membershipNumber,
    String firstName,
    String lastName,
    String email,
    String phone,
    LocalDate joinDate,
    MemberStatus status,
    // Emergency contact
    String emergencyContactName,
    String emergencyContactPhone,
    String emergencyContactRelationship,
    // Health information
    String[] medicalConditions,
    String[] allergies,
    String[] medications,
    String[] fitnessGoals,
    String experienceLevel,
    // Waiver
    boolean waiverSigned,
    LocalDate waiverSignedDate,
    boolean photoConsent,
    // App access: when the member last signed in (null: never), and whether they still have to
    // replace a temporary password from the gym. Staff use these to offer "Send login details".
    LocalDateTime lastLoginAt,
    boolean passwordChangeRequired
) {
    public static MemberResponse fromEntity(Member member) {
        return fromEntity(member, null);
    }

    public static MemberResponse fromEntity(Member member, User user) {
        return new MemberResponse(
            member.getId(),
            member.getUserId(),
            member.getGymId(),
            member.getOrganisationId(),
            member.getMembershipNumber(),
            user != null ? user.getFirstName() : null,
            user != null ? user.getLastName() : null,
            user != null ? user.getEmail() : null,
            user != null ? user.getPhone() : null,
            member.getJoinDate(),
            member.getStatus(),
            member.getEmergencyContactName(),
            member.getEmergencyContactPhone(),
            member.getEmergencyContactRelationship(),
            member.getMedicalConditions(),
            member.getAllergies(),
            member.getMedications(),
            member.getFitnessGoals(),
            member.getExperienceLevel(),
            member.isWaiverSigned(),
            member.getWaiverSignedDate(),
            member.isPhotoConsent(),
            user != null ? user.getLastLoginAt() : null,
            user != null && user.isMustChangePassword()
        );
    }
}
