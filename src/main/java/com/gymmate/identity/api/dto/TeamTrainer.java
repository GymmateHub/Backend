package com.gymmate.identity.api.dto;

import java.util.List;

/** An active trainer as the gym presents them: no account, contact or pay details. */
public record TeamTrainer(
        String firstName,
        String lastName,
        String profilePhotoUrl,
        String bio,
        List<String> specializations,
        List<String> certifications) {
}
