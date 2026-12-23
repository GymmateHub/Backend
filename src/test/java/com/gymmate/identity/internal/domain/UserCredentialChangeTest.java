package com.gymmate.identity.internal.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

class UserCredentialChangeTest {

    private final User user = User.builder()
            .credentialsChangedAt(Instant.parse("2026-12-23T08:58:21.174Z")).build();

    @Test
    void signingInDuringTheSecondOfTheChange_isAccepted() {
        // A token issued at 08:58:21.434 says 08:58:21.
        Date issuedAt = Date.from(Instant.parse("2026-12-23T08:58:21.434Z").truncatedTo(ChronoUnit.SECONDS));
        assertThat(user.isTokenIssuedBeforeCredentialChange(issuedAt)).isFalse();
    }

    @Test
    void anEarlierToken_isRefused() {
        Date issuedAt = Date.from(Instant.parse("2026-12-23T08:58:20Z"));
        assertThat(user.isTokenIssuedBeforeCredentialChange(issuedAt)).isTrue();
    }
}
