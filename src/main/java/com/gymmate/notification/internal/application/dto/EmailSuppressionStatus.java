package com.gymmate.notification.internal.application.dto;

import com.gymmate.notification.internal.domain.EmailSuppression;
import com.gymmate.notification.internal.domain.SuppressionReason;

import java.time.LocalDateTime;
import java.util.List;

/**
 * @param blocked whether emails to the address are skipped right now
 * @param entries what is recorded against it; can be non-empty while not blocked, as an address is
 *                only blocked after several transient bounces
 */
public record EmailSuppressionStatus(String email, boolean blocked, List<Entry> entries) {

    public record Entry(SuppressionReason reason, String bounceType, String bounceSubType, String diagnostic,
                        int transientBounceCount, LocalDateTime recordedAt) {

        public static Entry from(EmailSuppression suppression) {
            return new Entry(suppression.getReason(), suppression.getBounceType(), suppression.getBounceSubType(),
                    suppression.getDiagnosticCode(), suppression.getTransientBounceCount(), suppression.getCreatedAt());
        }
    }
}
