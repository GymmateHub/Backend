package com.gymmate.notification.internal.application;

import com.gymmate.notification.internal.application.dto.EmailSuppressionStatus;
import com.gymmate.notification.internal.domain.EmailSuppression;
import com.gymmate.notification.internal.domain.SuppressionReason;
import com.gymmate.notification.internal.application.port.EmailSuppressionRepository;
import com.gymmate.shared.exception.NotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Service managing email suppressions (hard bounces, soft bounce escalation, complaints, unsubscribes).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EmailSuppressionService {

    private final EmailSuppressionRepository suppressionRepository;

    /**
     * Threshold of consecutive transient bounces before escalating to permanent suppression.
     */
    private static final int TRANSIENT_BOUNCE_THRESHOLD = 3;

    /**
     * Check if an email address is actively suppressed.
     */
    @Transactional(readOnly = true)
    public boolean isSuppressed(String email) {
        if (email == null || email.isBlank()) {
            return false;
        }
        return suppressionRepository.findByEmailIgnoreCaseAndActiveTrue(email.trim())
                .map(s -> {
                    if (s.getReason() == SuppressionReason.TRANSIENT_BOUNCE) {
                        return s.getTransientBounceCount() >= TRANSIENT_BOUNCE_THRESHOLD;
                    }
                    return true;
                })
                .orElse(false);
    }

    /**
     * Suppress an email address permanently (hard bounce, complaint, unsubscribe).
     */
    @Transactional
    public void suppressPermanent(String email, SuppressionReason reason, String bounceType, String bounceSubType, String diagnosticCode, UUID organisationId, UUID gymId) {
        if (email == null || email.isBlank()) return;
        String normalizedEmail = email.trim().toLowerCase();

        Optional<EmailSuppression> existing = suppressionRepository.findByEmailIgnoreCaseAndActiveTrue(normalizedEmail);
        if (existing.isPresent()) {
            EmailSuppression suppression = existing.get();
            suppression.setReason(reason);
            suppression.setBounceType(bounceType);
            suppression.setBounceSubType(bounceSubType);
            suppression.setDiagnosticCode(diagnosticCode);
            suppression.setActive(true);
            suppressionRepository.save(suppression);
            log.warn("Updated permanent email suppression for {} (reason: {})", normalizedEmail, reason);
        } else {
            EmailSuppression suppression = EmailSuppression.builder()
                    .email(normalizedEmail)
                    .reason(reason)
                    .bounceType(bounceType)
                    .bounceSubType(bounceSubType)
                    .diagnosticCode(diagnosticCode)
                    .transientBounceCount(1)
                    .organisationId(organisationId)
                    .gymId(gymId)
                    .build();
            suppressionRepository.save(suppression);
            log.warn("Created permanent email suppression for {} (reason: {})", normalizedEmail, reason);
        }
    }

    /**
     * Record a transient (soft) bounce. If count reaches threshold, escalate to permanent.
     */
    @Transactional
    public void recordTransientBounce(String email, String bounceSubType, String diagnosticCode, UUID organisationId, UUID gymId) {
        if (email == null || email.isBlank()) return;
        String normalizedEmail = email.trim().toLowerCase();

        Optional<EmailSuppression> existing = suppressionRepository.findByEmailIgnoreCaseAndActiveTrue(normalizedEmail);
        if (existing.isPresent()) {
            EmailSuppression suppression = existing.get();
            suppression.incrementTransientBounce(bounceSubType, diagnosticCode);
            if (suppression.getTransientBounceCount() >= TRANSIENT_BOUNCE_THRESHOLD) {
                suppression.escalateToPermanent(diagnosticCode);
                log.error("Transient bounce threshold ({}) reached for {}. Escalated to permanent suppression.",
                        TRANSIENT_BOUNCE_THRESHOLD, normalizedEmail);
            } else {
                log.warn("Incremented transient bounce count for {} ({}/{})",
                        normalizedEmail, suppression.getTransientBounceCount(), TRANSIENT_BOUNCE_THRESHOLD);
            }
            suppressionRepository.save(suppression);
        } else {
            EmailSuppression suppression = EmailSuppression.builder()
                    .email(normalizedEmail)
                    .reason(SuppressionReason.TRANSIENT_BOUNCE)
                    .bounceType("Transient")
                    .bounceSubType(bounceSubType)
                    .diagnosticCode(diagnosticCode)
                    .transientBounceCount(1)
                    .organisationId(organisationId)
                    .gymId(gymId)
                    .build();
            suppressionRepository.save(suppression);
            log.warn("Recorded initial transient bounce for {}", normalizedEmail);
        }
    }

    /** Whether an address is blocked, and the active entries behind it. */
    @Transactional(readOnly = true)
    public EmailSuppressionStatus lookup(String email) {
        String normalized = normalize(email);
        return new EmailSuppressionStatus(normalized, isSuppressed(normalized), toEntries(activeEntries(normalized)));
    }

    /**
     * Lets an address receive email again. The entries stay in the table, inactive, as history; a
     * new bounce or complaint blocks the address afresh.
     *
     * @param unblockedBy id of the admin, kept on the entries
     * @return what was removed
     */
    @Transactional
    public EmailSuppressionStatus unblock(String email, String unblockedBy) {
        String normalized = normalize(email);
        List<EmailSuppression> active = activeEntries(normalized);
        if (active.isEmpty()) {
            throw new NotFoundException("This email address is not blocked");
        }
        EmailSuppressionStatus removed = new EmailSuppressionStatus(normalized, isSuppressed(normalized), toEntries(active));
        for (EmailSuppression suppression : active) {
            suppression.deactivate();
            suppression.setUpdatedBy(unblockedBy);
            suppressionRepository.save(suppression);
        }
        return removed;
    }

    private List<EmailSuppression> activeEntries(String normalizedEmail) {
        return suppressionRepository.findByEmailIgnoreCase(normalizedEmail).stream()
                .filter(EmailSuppression::isActive)
                .toList();
    }

    private static List<EmailSuppressionStatus.Entry> toEntries(List<EmailSuppression> suppressions) {
        return suppressions.stream().map(EmailSuppressionStatus.Entry::from).toList();
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
