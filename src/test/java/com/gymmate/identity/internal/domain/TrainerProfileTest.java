package com.gymmate.identity.internal.domain;

import com.gymmate.shared.exception.DomainException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TrainerProfileTest {

    @Test
    void trimsTextAndDropsRepeatsIgnoringCase() {
        TrainerProfile profile = TrainerProfile.of(" https://cdn.test/a.jpg ", " Coach ",
                List.of(" Yoga ", "yoga", "HIIT"), List.of("NASM CPT", "nasm cpt"));

        assertThat(profile).isEqualTo(new TrainerProfile("https://cdn.test/a.jpg", "Coach",
                List.of("Yoga", "HIIT"), List.of("NASM CPT")));
    }

    @Test
    void blankPhotoAndBioAreNone() {
        assertThat(TrainerProfile.of(" ", "", List.of(), List.of()))
                .isEqualTo(new TrainerProfile(null, null, List.of(), List.of()));
    }

    @Test
    void refusesWhatBreaksARule() {
        refuses("http://cdn.test/a.jpg", null, List.of(), List.of(), "profilePhotoUrl must be an https:// URL");
        refuses("javascript:alert(1)", null, List.of(), List.of(), "profilePhotoUrl must be an https:// URL");
        refuses("https://cdn.test/" + "a".repeat(500), null, List.of(), List.of(), "profilePhotoUrl is longer than 500");
        refuses(null, "a".repeat(1001), List.of(), List.of(), "bio is longer than 1000");
        refuses(null, null, List.of("Yoga", " "), List.of(), "specializations[1] is blank");
        refuses(null, null, List.of("a".repeat(51)), List.of(), "specializations[0] is longer than 50");
        refuses(null, null, Collections.nCopies(11, "Yoga"), List.of(), "specializations holds at most 10");
        refuses(null, null, List.of(), List.of("a".repeat(101)), "certifications[0] is longer than 100");
        refuses(null, null, List.of(), Collections.nCopies(21, "CPR"), "certifications holds at most 20");
    }

    private static void refuses(String photo, String bio, List<String> specializations, List<String> certifications,
                                String message) {
        assertThatThrownBy(() -> TrainerProfile.of(photo, bio, specializations, certifications))
                .isInstanceOf(DomainException.class).hasMessageContaining(message);
    }
}
