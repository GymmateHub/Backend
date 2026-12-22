package com.gymmate.identity.internal.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class TrainerCertificationsTest {

    @Test
    void readsAnArrayOfStrings() {
        assertThat(TrainerCertifications.displayNames("[\"NASM CPT\", \"CPR / AED\"]"))
                .containsExactly("NASM CPT", "CPR / AED");
    }

    @Test
    void readsAnArrayOfObjectsByName() {
        assertThat(TrainerCertifications.displayNames("""
                [{"name": "ACE Group Fitness", "issuer": "ACE", "year": 2021},
                 {"name": "Yoga Alliance RYT-200", "expires": "2027-01-01"}]
                """)).containsExactly("ACE Group Fitness", "Yoga Alliance RYT-200");
    }

    @Test
    void mixesStringsAndObjects_andSkipsEverythingElse() {
        assertThat(TrainerCertifications.displayNames("""
                ["NASM CPT", {"name": "CPR"}, 42, null, true, ["nested"], {"title": "no name"},
                 {"name": 7}, {"name": null}, {"name": "   "}, "  ", "  Kettlebell  "]
                """)).containsExactly("NASM CPT", "CPR", "Kettlebell");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "[]", "{}", "{\"name\": \"NASM\"}", "\"NASM\"", "42", "null", "[\"unclosed\"",
            "not json", "[{]"})
    void anythingElseReadsAsNoCertifications(String stored) {
        assertThat(TrainerCertifications.displayNames(stored)).isEmpty();
    }
}
