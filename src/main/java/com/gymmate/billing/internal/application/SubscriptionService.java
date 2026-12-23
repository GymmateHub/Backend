package com.gymmate.billing.internal.application;

import com.gymmate.billing.internal.application.port.OrganisationPlanPort;
import com.gymmate.billing.internal.domain.Subscription;
import com.gymmate.billing.internal.application.port.SubscriptionRepository;
import com.gymmate.billing.internal.domain.SubscriptionTier;
import com.gymmate.billing.internal.domain.SubscriptionUsage;
import com.gymmate.billing.internal.application.port.SubscriptionTierRepository;
import com.gymmate.billing.internal.application.port.SubscriptionUsageRepository;
import com.gymmate.billing.internal.application.StripePaymentService;
import com.gymmate.billing.internal.application.port.OrganisationBillingInfoProvider;
import com.gymmate.configuration.api.MessageTemplateConfigApi;
import com.gymmate.configuration.api.dto.RenderedEmail;
import com.gymmate.shared.constants.SubscriptionStatus;
import com.gymmate.shared.exception.ConflictException;
import com.gymmate.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.gymmate.notification.api.EmailApi;
import com.gymmate.notification.api.NotificationApi;
import com.gymmate.shared.constants.NotificationPriority;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class SubscriptionService {

    private final SubscriptionRepository SubscriptionRepository;
    private final SubscriptionTierRepository tierRepository;
    private final SubscriptionUsageRepository usageRepository;
    private final StripePaymentService stripePaymentService;
    private final EmailApi emailService;
    private final NotificationApi notificationService;
    private final OrganisationBillingInfoProvider organisationBillingInfoProvider;
    private final MessageTemplateConfigApi messageTemplateConfigApi;
    private final OrganisationPlanPort organisationPlanPort;

    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    public Subscription createSubscription(UUID organisationId, String tierName, boolean startTrial) {
        return createSubscription(organisationId, tierName, startTrial, null, true);
    }

    /**
     * Create a subscription with optional Stripe billing integration.
     *
     * @param organisationId      The organisation ID
     * @param tierName            The subscription tier name
     * @param startTrial          Whether to start a trial period
     * @param paymentMethodId     Stripe PaymentMethod ID (pm_xxx) for billing
     * @param enableStripeBilling Whether to create subscription in Stripe
     * @return The created subscription
     */
    public Subscription createSubscription(UUID organisationId, String tierName, boolean startTrial,
            String paymentMethodId, boolean enableStripeBilling) {
        // Check if organisation already has a subscription
        SubscriptionRepository.findByOrganisationId(organisationId)
                .ifPresent(existing -> {
                    throw new IllegalStateException("Organisation already has an active subscription");
                });

        SubscriptionTier tier = tierRepository.findByName(tierName)
                .orElseThrow(() -> new IllegalArgumentException("Subscription tier not found: " + tierName));

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime periodEnd = now.plusMonths(1);

        Subscription subscription = Subscription.builder()
                .organisationId(organisationId)
                .tier(tier)
                .status(startTrial ? SubscriptionStatus.TRIAL : SubscriptionStatus.ACTIVE)
                .currentPeriodStart(now)
                .currentPeriodEnd(periodEnd)
                .currentMemberCount(0)
                .currentLocationCount(1)
                .build();

        if (startTrial) {
            int trialDays = tier.getTrialDays() != null ? tier.getTrialDays() : 14;
            subscription.setTrialStart(now);
            subscription.setTrialEnd(now.plusDays(trialDays));
            subscription.setCurrentPeriodEnd(now.plusDays(trialDays)); // Trial period end
        }

        subscription = SubscriptionRepository.save(subscription);

        // Create initial usage record
        createUsageRecord(subscription);

        // Integrate with Stripe if enabled and tier has Stripe pricing configured
        if (enableStripeBilling && tier.getStripePriceId() != null && !tier.getStripePriceId().isBlank()) {
            try {
                // Attach payment method if provided
                if (paymentMethodId != null && !paymentMethodId.isBlank()) {
                    stripePaymentService.attachPaymentMethod(organisationId, paymentMethodId, true);
                }

                // Create Stripe subscription
                stripePaymentService.createStripeSubscriptionForOrganisation(organisationId, tier, startTrial);
                log.info("Created Stripe subscription for organisation {} with tier {}", organisationId, tierName);
            } catch (Exception e) {
                log.warn("Failed to create Stripe subscription for organisation {}: {}. " +
                        "Subscription created locally only.", organisationId, e.getMessage());
                // Continue with local subscription - Stripe can be configured later
            }
        }

        log.info("Created subscription for organisation {} with tier {} (trial: {})", organisationId, tierName,
                startTrial);
        return subscription;
    }

    @Transactional(readOnly = true)
    public Optional<Subscription> findSubscription(UUID organisationId) {
        return SubscriptionRepository.findByOrganisationId(organisationId);
    }

    public Subscription getSubscription(UUID organisationId) {
        return SubscriptionRepository.findByOrganisationId(organisationId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "No subscription found for organisation: " + organisationId));
    }

    public Subscription upgradeSubscription(UUID organisationId, String newTierName) {
        Subscription subscription = getSubscription(organisationId);
        SubscriptionTier newTier = tierRepository.findByName(newTierName)
                .orElseThrow(() -> new IllegalArgumentException("Subscription tier not found: " + newTierName));

        if (subscription.getTier().getPrice().compareTo(newTier.getPrice()) >= 0) {
            throw new IllegalArgumentException("New tier must be a higher tier");
        }

        if (newTier.getPrice().compareTo(java.math.BigDecimal.ZERO) > 0) {
            stripePaymentService.updateStripeSubscriptionTier(organisationId, newTier, true);
        }

        subscription.upgradeTier(newTier);
        SubscriptionRepository.save(subscription);
        organisationPlanPort.apply(subscription);

        log.info("Upgraded subscription for organisation {} to tier {}", organisationId, newTierName);
        return subscription;
    }

    public Subscription downgradeSubscription(UUID organisationId, String newTierName) {
        Subscription subscription = getSubscription(organisationId);
        SubscriptionTier newTier = tierRepository.findByName(newTierName)
                .orElseThrow(() -> new IllegalArgumentException("Subscription tier not found: " + newTierName));

        if (subscription.getTier().getPrice().compareTo(newTier.getPrice()) <= 0) {
            throw new IllegalArgumentException("New tier must be a lower tier");
        }

        // Check if current usage fits in new tier
        if (subscription.getCurrentMemberCount() > newTier.getMaxMembers()) {
            throw new IllegalArgumentException(
                    String.format("Cannot downgrade: Current member count (%d) exceeds new tier limit (%d)",
                            subscription.getCurrentMemberCount(), newTier.getMaxMembers()));
        }

        if (newTier.getPrice().compareTo(java.math.BigDecimal.ZERO) > 0) {
            stripePaymentService.updateStripeSubscriptionTier(organisationId, newTier, false);
        }

        subscription.upgradeTier(newTier);
        SubscriptionRepository.save(subscription);
        organisationPlanPort.apply(subscription);

        log.info("Downgraded subscription for organisation {} to tier {}", organisationId, newTierName);
        return subscription;
    }

    /**
     * Puts an organisation on a plan without Stripe (platform admins only).
     *
     * @param expiresAt when the plan ends; null for one year from now
     * @throws ConflictException when Stripe bills the organisation: it would go on charging for
     *         the old plan, and its webhooks would overwrite the change
     */
    public Subscription changePlanByAdmin(UUID organisationId, String tierName, LocalDateTime expiresAt) {
        SubscriptionTier tier = tierRepository.findByName(tierName)
                .orElseThrow(() -> new IllegalArgumentException("Subscription tier not found: " + tierName));
        organisationBillingInfoProvider.findBillingInfo(organisationId)
                .orElseThrow(() -> new ResourceNotFoundException("Organisation", organisationId.toString()));

        Subscription subscription = findSubscription(organisationId)
                .orElseGet(() -> Subscription.builder().organisationId(organisationId).build());
        if (subscription.getStripeSubscriptionId() != null) {
            throw new ConflictException("Stripe bills this organisation. Change its plan through billing instead.");
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime until = expiresAt != null ? expiresAt : now.plusYears(1);
        subscription.grant(tier, now, until);
        Subscription saved = SubscriptionRepository.save(subscription);

        // Usage periods may not overlap: stretch the current one, or open one if none is running.
        usageRepository.findBySubscriptionAndPeriod(saved.getId(), now).ifPresentOrElse(usage -> {
            usage.setBillingPeriodEnd(until);
            usageRepository.save(usage);
        }, () -> createUsageRecord(saved));

        organisationPlanPort.apply(saved);
        log.info("Platform admin put organisation {} on tier {} until {}", organisationId, tierName, until);
        return saved;
    }

    public Subscription cancelSubscription(UUID organisationId, boolean immediate) {
        Subscription subscription = getSubscription(organisationId);

        if (immediate) {
            subscription.setStatus(SubscriptionStatus.CANCELLED);
            subscription.setCancelledAt(LocalDateTime.now());
        } else {
            subscription.cancelAtPeriodEnd();
        }

        SubscriptionRepository.save(subscription);

        log.info("Cancelled subscription for organisation {} (immediate: {})", organisationId, immediate);
        return subscription;
    }

    public Subscription reactivateSubscription(UUID organisationId) {
        Subscription subscription = getSubscription(organisationId);

        if (subscription.getStatus() == SubscriptionStatus.CANCELLED) {
            throw new IllegalStateException(
                    "Cannot reactivate a cancelled subscription. Please create a new subscription.");
        }

        subscription.reactivate();
        subscription.activate();
        SubscriptionRepository.save(subscription);

        log.info("Reactivated subscription for organisation {}", organisationId);
        return subscription;
    }

    public void updateMemberCount(UUID organisationId, Integer memberCount) {
        Subscription subscription = getSubscription(organisationId);
        subscription.updateMemberCount(memberCount);
        SubscriptionRepository.save(subscription);

        // Update current usage record
        SubscriptionUsage usage = getCurrentUsage(subscription.getId());
        usage.updateMemberCount(memberCount);
        usageRepository.save(usage);

        // Check if upgrade notification is needed
        if (usage.needsUpgradeNotification()) {
            log.warn("Organisation {} should consider upgrading - overage cost exceeds 50% of base cost",
                    organisationId);

            // Send in-app notification
            notificationService.createAndBroadcast(
                    "📈 Consider Upgrading Your Plan",
                    "Your current usage has exceeded your plan limits. Overage charges now exceed 50% of your base plan cost. "
                            + "Upgrading to a higher tier could save you money.",
                    organisationId,
                    NotificationPriority.MEDIUM,
                    "SUBSCRIPTION_UPGRADE_SUGGESTED",
                    Map.of(
                            "currentTier", subscription.getTier().getName(),
                            "memberCount", memberCount,
                            "memberLimit", subscription.getTier().getMaxMembers()
                    ));

            // Send email to organisation contact
            organisationBillingInfoProvider.findBillingInfo(organisationId).ifPresent(org -> {
                String email = org.preferredEmail();
                if (email != null && !email.isBlank()) {
                    RenderedEmail rendered = messageTemplateConfigApi.renderEmail(
                            "EMAIL_BILLING_UPGRADE_SUGGESTED",
                            organisationId,
                            Map.of(
                                    "organisationName", org.name(),
                                    "memberCount", memberCount,
                                    "memberLimit", subscription.getTier().getMaxMembers(),
                                    "currentTier", subscription.getTier().getName(),
                                    "frontendUrl", frontendUrl));
                    if (rendered.enabled()) {
                        emailService.sendHtmlEmail(email, rendered.subject(), rendered.htmlBody());
                    }
                }
            });
        }
    }

    public void renewSubscription(UUID organisationId) {
        Subscription subscription = getSubscription(organisationId);

        LocalDateTime newStart = subscription.getCurrentPeriodEnd();
        LocalDateTime newEnd = newStart.plusMonths(1);

        subscription.renewPeriod(newStart, newEnd);

        if (subscription.getCancelAtPeriodEnd()) {
            subscription.setStatus(SubscriptionStatus.CANCELLED);
        }

        SubscriptionRepository.save(subscription);

        // Create new usage record for new period
        createUsageRecord(subscription);

        log.info("Renewed subscription for organisation {}", organisationId);
    }

    public List<SubscriptionTier> getAllActiveTiers() {
        return tierRepository.findByActiveTrueOrderBySortOrder();
    }

    public List<SubscriptionTier> getFeaturedTiers() {
        return tierRepository.findFeaturedTiers();
    }

    public SubscriptionUsage getCurrentUsage(UUID subscriptionId) {
        LocalDateTime now = LocalDateTime.now();
        return usageRepository.findBySubscriptionAndPeriod(subscriptionId, now)
                .orElseThrow(() -> new IllegalStateException("No current usage record found"));
    }

    public List<SubscriptionUsage> getOrganisationUsageHistory(UUID organisationId) {
        return usageRepository.findByOrganisationId(organisationId);
    }

    private void createUsageRecord(Subscription subscription) {
        SubscriptionUsage usage = SubscriptionUsage.builder()
                .subscription(subscription)
                .billingPeriodStart(subscription.getCurrentPeriodStart())
                .billingPeriodEnd(subscription.getCurrentPeriodEnd())
                .memberCount(subscription.getCurrentMemberCount())
                .baseCost(subscription.getTier().getPrice())
                .totalCost(subscription.getTier().getPrice())
                .build();

        usageRepository.save(usage);
    }

    // Background job methods
    @Async
    public void processExpiredSubscriptions() {
        List<Subscription> expiredSubscriptions = SubscriptionRepository
                .findExpiredSubscriptions(LocalDateTime.now(), SubscriptionStatus.ACTIVE);

        for (Subscription subscription : expiredSubscriptions) {
            try {
                subscription.markExpired();
                SubscriptionRepository.save(subscription);

                UUID orgId = subscription.getOrganisationId();
                OrganisationBillingInfoProvider.BillingInfo org = organisationBillingInfoProvider.findBillingInfo(orgId).orElse(null);
                String orgName = org != null ? org.name() : "Your Gym";

                // Notify via SSE
                notificationService.createAndBroadcast(
                        "Subscription Expired",
                        "Your subscription has expired. Please renew to continue using GymMate.",
                        orgId,
                        NotificationPriority.HIGH,
                        "SUBSCRIPTION_EXPIRED",
                        Map.of("subscriptionId", subscription.getId()));

                // Notify via Email
                if (org != null && org.contactEmail() != null) {
                    emailService.sendSubscriptionExpiredEmail(
                            org.contactEmail(),
                            orgName,
                            java.time.LocalDate.now());
                }

                log.info("Marked subscription as expired for organisation {}", orgId);
            } catch (Exception e) {
                log.error("Error processing expired subscription for organisation {}",
                        subscription.getOrganisationId(), e);
            }
        }
    }

    /**
     * Suspend subscriptions that have been PAST_DUE longer than the grace period
     * (Subscription.PAST_DUE_GRACE_PERIOD_DAYS). The failure emails already went out
     * at each webhook-driven payment failure (see AdminNotificationEventListener /
     * PaymentNotificationService) — this is the enforcement step once that grace
     * period has run out with no successful retry.
     */
    @Async
    public void escalatePastDueSubscriptions() {
        LocalDateTime graceCutoff = LocalDateTime.now().minusDays(Subscription.PAST_DUE_GRACE_PERIOD_DAYS);
        List<Subscription> stalePastDue = SubscriptionRepository.findStalePastDueSubscriptions(graceCutoff);

        for (Subscription subscription : stalePastDue) {
            try {
                subscription.suspend();
                SubscriptionRepository.save(subscription);

                UUID orgId = subscription.getOrganisationId();
                notificationService.createAndBroadcast(
                        "Subscription Suspended",
                        "Your subscription has been suspended after a payment failure was not resolved within the grace period. Please update your payment method to restore access.",
                        orgId,
                        NotificationPriority.CRITICAL,
                        "SUBSCRIPTION_SUSPENDED",
                        Map.of("subscriptionId", subscription.getId()));

                log.warn("Suspended subscription {} for organisation {} — past due since {}",
                        subscription.getId(), orgId, subscription.getPastDueSince());
            } catch (Exception e) {
                log.error("Error suspending past-due subscription {}", subscription.getId(), e);
            }
        }
    }

    @Async
    public void notifyUpcomingRenewals() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime threeDaysFromNow = now.plusDays(3);

        List<Subscription> upcomingRenewals = SubscriptionRepository
                .findSubscriptionsExpiringBetween(now, threeDaysFromNow);

        for (Subscription subscription : upcomingRenewals) {
            try {
                UUID orgId = subscription.getOrganisationId();
                OrganisationBillingInfoProvider.BillingInfo org = organisationBillingInfoProvider.findBillingInfo(orgId).orElse(null);
                String orgName = org != null ? org.name() : "Your Gym";

                // Notify via SSE
                notificationService.createAndBroadcast(
                        "Subscription Renewal",
                        "Your subscription will renew in 3 days.",
                        orgId,
                        NotificationPriority.MEDIUM,
                        "SUBSCRIPTION_RENEWAL",
                        Map.of("subscriptionId", subscription.getId(), "renewalDate",
                                subscription.getCurrentPeriodEnd()));

                // Notify via Email
                if (org != null && org.contactEmail() != null) {
                    emailService.sendSubscriptionRenewalEmail(
                            org.contactEmail(),
                            orgName,
                            subscription.getTier().getName(),
                            subscription.getCurrentPeriodEnd().toLocalDate(),
                            subscription.getTier().getPrice());
                }

                log.info("Notified organisation {} of upcoming renewal", orgId);
            } catch (Exception e) {
                log.error("Error notifying renewal for organisation {}", subscription.getOrganisationId(), e);
            }
        }
    }

    @Async
    public void notifyTrialEndings() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime twoDaysFromNow = now.plusDays(2);

        List<Subscription> endingTrials = SubscriptionRepository
                .findTrialsEndingBetween(now, twoDaysFromNow);

        for (Subscription subscription : endingTrials) {
            try {
                UUID orgId = subscription.getOrganisationId();
                OrganisationBillingInfoProvider.BillingInfo org = organisationBillingInfoProvider.findBillingInfo(orgId).orElse(null);
                String orgName = org != null ? org.name() : "Your Gym";

                // Notify via SSE
                notificationService.createAndBroadcast(
                        "Trial Ending Soon",
                        "Your free trial is ending in 2 days. Upgrade now to keep using GymMate.",
                        orgId,
                        NotificationPriority.HIGH,
                        "TRIAL_ENDING",
                        Map.of("subscriptionId", subscription.getId(), "trialEnd", subscription.getTrialEnd()));

                // Notify via Email
                if (org != null && org.contactEmail() != null) {
                    emailService.sendTrialEndingEmail(
                            org.contactEmail(),
                            orgName,
                            subscription.getTrialEnd().toLocalDate());
                }

                log.info("Notified organisation {} of trial ending", orgId);
            } catch (Exception e) {
                log.error("Error notifying trial ending for organisation {}", subscription.getOrganisationId(), e);
            }
        }
    }
}
