package com.gymmate.identity.internal.application.dto;

import java.util.List;
import java.util.UUID;

/**
 * A trainer as members see them ({@code GET /api/trainers/team}): who they are and what they
 * teach, nothing about their employment. Pay, commission, hire date, employment type,
 * availability and contact details stay in the staff-only {@link TrainerResponse}.
 *
 * @param id               the trainer's id, the value {@code ScheduleResponse.trainerId} holds
 * @param specializations  never null; {@code []} when none
 * @param certifications   display names; never null, {@code []} when none
 */
public record TeamTrainerResponse(
        UUID id,
        String firstName,
        String lastName,
        String profilePhotoUrl,
        String bio,
        List<String> specializations,
        List<String> certifications,
        boolean acceptingClients) {
}
