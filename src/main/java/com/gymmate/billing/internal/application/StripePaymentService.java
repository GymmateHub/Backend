package com.gymmate.billing.internal.application;

import com.gymmate.billing.internal.domain.GymInvoice;
import com.gymmate.billing.internal.domain.PaymentRefund;
import com.gymmate.billing.internal.domain.GymPaymentAccount;
import com.gymmate.billing.internal.application.port.GymPaymentAccountPort;
import com.gymmate.billing.internal.application.port.OrganisationBillingInfoProvider;
import com.gymmate.billing.internal.application.dto.InvoiceResponse;
import com.gymmate.billing.internal.application.dto.PaymentMethodResponse;
import com.gymmate.billing.internal.application.dto.RefundRequest;
import com.gymmate.billing.internal.application.dto.RefundResponse;
import com.gymmate.billing.internal.application.port.GymInvoiceRepository;
import com.gymmate.billing.internal.application.port.PaymentMethodRepository;
import com.gymmate.billing.internal.application.port.PaymentRefundRepository;
import com.gymmate.shared.integration.StripeSettings;
import com.gymmate.shared.constants.InvoiceStatus;
import com.gymmate.shared.constants.PaymentMethodOwnerType;
import com.gymmate.shared.constants.PaymentMethodType;
import com.gymmate.shared.constants.RefundStatus;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.util.UtilityService;
import com.gymmate.billing.internal.domain.Subscription;
import com.gymmate.billing.internal.application.port.SubscriptionRepository;
import com.gymmate.billing.internal.domain.SubscriptionTier;
import com.stripe.exception.StripeException;
import com.stripe.model.*;
import com.stripe.param.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Service for handling Stripe platform payments (Organisation → GymMate).
 * Manages customer creation, payment methods, subscriptions, and invoices.
 *
 * IMPORTANT: Subscriptions are at the ORGANISATION level, not gym level.
 * Payment methods and invoices can be gym-specific for Stripe Connect
 * scenarios.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class StripePaymentService {

    private final StripeSettings stripeConfig;
    private final GymPaymentAccountPort gymAccounts;
    private final OrganisationBillingInfoProvider organisationBillingInfoProvider;
    private final SubscriptionRepository subscriptionRepository;
    private final PaymentMethodRepository paymentMethodRepository;
    private final GymInvoiceRepository invoiceRepository;
    private final PaymentRefundRepository paymentRefundRepository;
    private final UtilityService utilityService;

    // ==================== Organisation-level operations ====================

    /**
     * Create or get a Stripe customer for an organisation.
     * The Stripe customer represents the organisation (billing entity).
     */
    @Transactional
    public String createOrGetStripeCustomerForOrganisation(UUID organisationId) {
        OrganisationBillingInfoProvider.BillingInfo organisation = getOrganisation(organisationId);
        Subscription subscription = getSubscriptionByOrganisationId(organisationId);

        // Return existing customer ID if present
        if (subscription.getStripeCustomerId() != null) {
            return subscription.getStripeCustomerId();
        }

        validateStripeConfigured();

        try {
            CustomerCreateParams params = CustomerCreateParams.builder()
                    .setEmail(organisation.contactEmail())
                    .setName(organisation.name())
                    .putMetadata("organisation_id", organisationId.toString())
                    .build();

            Customer customer = Customer.create(params);

            // Update subscription with Stripe customer ID
            subscription.setStripeCustomerId(customer.getId());
            subscriptionRepository.save(subscription);

            log.info("Created Stripe customer {} for organisation {}", customer.getId(), organisationId);
            return customer.getId();

        } catch (StripeException e) {
            log.error("Failed to create Stripe customer for organisation {}: {}", organisationId, e.getMessage());
            throw new DomainException("STRIPE_CUSTOMER_CREATE_FAILED",
                    "Failed to create payment profile: " + e.getMessage());
        }
    }

    /**
     * Create a Stripe subscription for an organisation.
     */
    @Transactional
    public void createStripeSubscriptionForOrganisation(UUID organisationId, SubscriptionTier tier,
            boolean startTrial) {
        String customerId = createOrGetStripeCustomerForOrganisation(organisationId);
        Subscription subscription = getSubscriptionByOrganisationId(organisationId);

        validateStripeConfigured();

        // Skip if already has Stripe subscription
        if (subscription.getStripeSubscriptionId() != null) {
            log.info("Organisation {} already has Stripe subscription {}", organisationId,
                    subscription.getStripeSubscriptionId());
            return;
        }

        // Check if tier has a Stripe price ID configured
        if (tier.getStripePriceId() == null || tier.getStripePriceId().isBlank()) {
            log.warn("Tier {} does not have a Stripe price ID configured. Subscription created without Stripe billing.",
                    tier.getName());
            return;
        }

        try {
            SubscriptionCreateParams.Builder paramsBuilder = SubscriptionCreateParams.builder()
                    .setCustomer(customerId)
                    .addItem(SubscriptionCreateParams.Item.builder()
                            .setPrice(tier.getStripePriceId())
                            .build())
                    .putMetadata("organisation_id", organisationId.toString())
                    .putMetadata("tier_name", tier.getName());

            // Add trial if requested
            if (startTrial && tier.getTrialDays() != null && tier.getTrialDays() > 0) {
                paramsBuilder.setTrialPeriodDays(tier.getTrialDays().longValue());
            }

            com.stripe.model.Subscription stripeSubData = com.stripe.model.Subscription.create(paramsBuilder.build());

            // Update our subscription with Stripe ID
            subscription.setStripeSubscriptionId(stripeSubData.getId());
            subscriptionRepository.save(subscription);

            log.info("Created Stripe subscription {} for organisation {}", stripeSubData.getId(), organisationId);

        } catch (StripeException e) {
            log.error("Failed to create Stripe subscription for organisation {}: {}", organisationId, e.getMessage());
            throw new DomainException("STRIPE_SUBSCRIPTION_CREATE_FAILED",
                    "Failed to create subscription: " + e.getMessage());
        }
    }

    /**
     * Cancel a Stripe subscription for an organisation.
     */
    @Transactional
    public void cancelStripeSubscriptionForOrganisation(UUID organisationId, boolean immediate) {
        Subscription subscription = getSubscriptionByOrganisationId(organisationId);

        if (subscription.getStripeSubscriptionId() == null) {
            log.info("Organisation {} has no Stripe subscription to cancel", organisationId);
            return;
        }

        validateStripeConfigured();

        try {
            com.stripe.model.Subscription stripeSubData = com.stripe.model.Subscription
                    .retrieve(subscription.getStripeSubscriptionId());

            if (immediate) {
                stripeSubData.cancel();
                log.info("Immediately cancelled Stripe subscription {} for organisation {}",
                        subscription.getStripeSubscriptionId(), organisationId);
            } else {
                stripeSubData.update(SubscriptionUpdateParams.builder()
                        .setCancelAtPeriodEnd(true)
                        .build());
                log.info("Scheduled cancellation of Stripe subscription {} for organisation {} at period end",
                        subscription.getStripeSubscriptionId(), organisationId);
            }

        } catch (StripeException e) {
            log.error("Failed to cancel Stripe subscription for organisation {}: {}", organisationId, e.getMessage());
            throw new DomainException("STRIPE_SUBSCRIPTION_CANCEL_FAILED",
                    "Failed to cancel subscription: " + e.getMessage());
        }
    }

    /**
     * Update (upgrade/downgrade) an organisation's Stripe subscription tier with proration.
     * Requires Stripe to be configured and an active payment method / Stripe subscription.
     */
    @Transactional
    public void updateStripeSubscriptionTier(UUID organisationId, SubscriptionTier newTier, boolean isUpgrade) {
        validateStripeConfigured();

        if (newTier.getStripePriceId() == null || newTier.getStripePriceId().isBlank()) {
            throw new DomainException("STRIPE_PRICE_NOT_CONFIGURED",
                    "Selected subscription tier does not have billing configured");
        }

        Subscription subscription = getSubscriptionByOrganisationId(organisationId);

        if (subscription.getStripeSubscriptionId() == null) {
            if (paymentMethodRepository.findByOrganisationId(organisationId).isEmpty()) {
                throw new DomainException("PAYMENT_METHOD_REQUIRED",
                        "Please add a payment method before changing subscription tiers");
            }
            createStripeSubscriptionForOrganisation(organisationId, newTier, false);
            return;
        }

        try {
            com.stripe.model.Subscription stripeSub = com.stripe.model.Subscription
                    .retrieve(subscription.getStripeSubscriptionId());

            String itemId = stripeSub.getItems().getData().stream()
                    .findFirst()
                    .map(com.stripe.model.SubscriptionItem::getId)
                    .orElseThrow(() -> new DomainException("STRIPE_SUBSCRIPTION_INVALID",
                            "Stripe subscription has no active line item"));

            SubscriptionUpdateParams.Builder params = SubscriptionUpdateParams.builder()
                    .addItem(SubscriptionUpdateParams.Item.builder()
                            .setId(itemId)
                            .setPrice(newTier.getStripePriceId())
                            .build())
                    .setProrationBehavior(SubscriptionUpdateParams.ProrationBehavior.CREATE_PRORATIONS);

            if (isUpgrade) {
                params.setPaymentBehavior(SubscriptionUpdateParams.PaymentBehavior.ERROR_IF_INCOMPLETE);
            }

            stripeSub.update(params.build());
            log.info("Updated Stripe subscription {} for organisation {} to tier {}",
                    subscription.getStripeSubscriptionId(), organisationId, newTier.getName());
        } catch (StripeException e) {
            log.error("Failed to update Stripe subscription for organisation {}: {}", organisationId, e.getMessage());
            throw new DomainException("STRIPE_SUBSCRIPTION_UPDATE_FAILED",
                    "Failed to process subscription tier change: " + e.getMessage());
        }
    }

    /**
     * Get invoices for an organisation.
     */
    public List<InvoiceResponse> getInvoicesForOrganisation(UUID organisationId) {
        Subscription subscription = getSubscriptionByOrganisationId(organisationId);

        // Return from our database first (invoices are stored per organisation)
        List<GymInvoice> localInvoices = invoiceRepository.findByOrganisationIdOrderByCreatedAtDesc(organisationId);
        if (!localInvoices.isEmpty()) {
            return localInvoices.stream()
                    .map(this::toInvoiceResponse)
                    .collect(Collectors.toList());
        }

        // If no local invoices and we have a Stripe customer, fetch from Stripe
        if (subscription.getStripeCustomerId() != null && stripeConfig.isConfigured()) {
            return fetchInvoicesFromStripeForOrganisation(organisationId, subscription.getStripeCustomerId());
        }

        return List.of();
    }

    /**
     * Fetch invoices from Stripe and cache them locally.
     */
    @Transactional
    public List<InvoiceResponse> fetchInvoicesFromStripeForOrganisation(UUID organisationId, String customerId) {
        try {
            InvoiceListParams params = InvoiceListParams.builder()
                    .setCustomer(customerId)
                    .setLimit(100L)
                    .build();

            InvoiceCollection invoices = Invoice.list(params);

            return invoices.getData().stream()
                    .map(invoice -> {
                        GymInvoice localInvoice = saveInvoiceFromStripeForOrganisation(organisationId, invoice);
                        return toInvoiceResponse(localInvoice);
                    })
                    .collect(Collectors.toList());

        } catch (StripeException e) {
            log.error("Failed to fetch invoices from Stripe: {}", e.getMessage());
            return List.of();
        }
    }

    // ==================== Organisation-level payment method operations
    // ====================

    /**
     * Attach a payment method to an organisation's Stripe customer.
     */
    @Transactional
    public PaymentMethodResponse attachPaymentMethod(UUID organisationId, String stripePaymentMethodId,
            boolean setAsDefault) {
        String customerId = createOrGetStripeCustomerForOrganisation(organisationId);

        validateStripeConfigured();

        try {
            // Attach payment method to customer
            com.stripe.model.PaymentMethod stripePaymentMethod = com.stripe.model.PaymentMethod
                    .retrieve(stripePaymentMethodId);
            stripePaymentMethod.attach(PaymentMethodAttachParams.builder()
                    .setCustomer(customerId)
                    .build());

            // Set as default if requested
            if (setAsDefault) {
                Customer customer = Customer.retrieve(customerId);
                customer.update(CustomerUpdateParams.builder()
                        .setInvoiceSettings(CustomerUpdateParams.InvoiceSettings.builder()
                                .setDefaultPaymentMethod(stripePaymentMethodId)
                                .build())
                        .build());

                // Clear existing defaults in our database for this organisation
                paymentMethodRepository.clearDefaultForOrganisation(organisationId);
            }

            // Save payment method to our database
            com.gymmate.billing.internal.domain.PaymentMethod savedMethod = savePaymentMethod(organisationId, null,
                    stripePaymentMethod, setAsDefault);

            log.info("Attached payment method {} to organisation {}", stripePaymentMethodId, organisationId);
            return toPaymentMethodResponse(savedMethod);

        } catch (StripeException e) {
            log.error("Failed to attach payment method for organisation {}: {}", organisationId, e.getMessage());
            throw new DomainException("STRIPE_PAYMENT_METHOD_ATTACH_FAILED",
                    "Failed to attach payment method: " + e.getMessage());
        }
    }

    /**
     * Get all payment methods for an organisation.
     */
    public List<PaymentMethodResponse> getPaymentMethods(UUID organisationId) {
        return paymentMethodRepository.findByOrganisationId(organisationId)
                .stream()
                .map(this::toPaymentMethodResponse)
                .collect(Collectors.toList());
    }

    /**
     * Remove a payment method from an organisation.
     */
    @Transactional
    public void removePaymentMethod(UUID organisationId, UUID paymentMethodId) {
        com.gymmate.billing.internal.domain.PaymentMethod method = paymentMethodRepository.findById(paymentMethodId)
                .orElseThrow(() -> new DomainException("PAYMENT_METHOD_NOT_FOUND", "Payment method not found"));

        // Verify ownership via organisation
        if (!organisationId.equals(method.getOrganisationId())) {
            throw new DomainException("PAYMENT_METHOD_ACCESS_DENIED", "You don't have access to this payment method");
        }

        validateStripeConfigured();

        try {
            // Detach from Stripe
            com.stripe.model.PaymentMethod stripeMethod = com.stripe.model.PaymentMethod
                    .retrieve(method.getStripePaymentMethodId());
            stripeMethod.detach();

            // Delete from our database
            paymentMethodRepository.delete(method);

            log.info("Removed payment method {} from organisation {}", paymentMethodId, organisationId);

        } catch (StripeException e) {
            log.error("Failed to remove payment method: {}", e.getMessage());
            throw new DomainException("STRIPE_PAYMENT_METHOD_REMOVE_FAILED",
                    "Failed to remove payment method: " + e.getMessage());
        }
    }

    /**
     * Process a refund for a payment.
     */
    @Transactional
    public RefundResponse processRefund(UUID gymId, RefundRequest request) {
        GymPaymentAccount gym = getGym(gymId);
        UUID organisationId = getOrganisationIdFromGym(gym);

        validateStripeConfigured();

        try {
            RefundCreateParams.Builder paramsBuilder = RefundCreateParams.builder()
                    .setPaymentIntent(request.paymentIntentId());

            if (request.amount() != null) {
                paramsBuilder.setAmount(request.amount().multiply(BigDecimal.valueOf(100)).longValue());
            }

            if (request.reason() != null && !request.reason().isEmpty()) {
                paramsBuilder.setReason(RefundCreateParams.Reason.REQUESTED_BY_CUSTOMER);
            }

            Refund refund = Refund.create(paramsBuilder.build());

            // Save refund to database with organisation context
            PaymentRefund paymentRefund = PaymentRefund.builder()
                    .organisationId(organisationId)
                    .gymId(gymId)
                    .stripeRefundId(refund.getId())
                    .stripePaymentIntentId(request.paymentIntentId())
                    .stripeChargeId(refund.getCharge())
                    .amount(BigDecimal.valueOf(refund.getAmount()).divide(BigDecimal.valueOf(100)))
                    .currency(refund.getCurrency().toUpperCase())
                    .status(RefundStatus.valueOf(refund.getStatus().toUpperCase()))
                    .reason(request.reason())
                    .receiptNumber(refund.getReceiptNumber())
                    .stripeCreatedAt(utilityService.secondsToLocalDateTime(refund.getCreated()))
                    .build();

            paymentRefundRepository.save(paymentRefund);

            log.info("Processed refund {} for organisation {} (gym {}) on payment {}",
                    refund.getId(), organisationId, gymId, request.paymentIntentId());

            return new RefundResponse(
                    refund.getId(),
                    request.paymentIntentId(),
                    paymentRefund.getAmount(),
                    paymentRefund.getCurrency(),
                    paymentRefund.getStatus().name(),
                    request.reason(),
                    paymentRefund.getStripeCreatedAt());

        } catch (StripeException e) {
            log.error("Failed to process refund for organisation {}: {}", organisationId, e.getMessage());
            throw new DomainException("STRIPE_REFUND_FAILED",
                    "Failed to process refund: " + e.getMessage());
        }
    }

    /**
     * Get refund history for an organisation (via gym context).
     */
    @Transactional(readOnly = true)
    public List<RefundResponse> getRefundHistory(UUID gymId) {
        GymPaymentAccount gym = getGym(gymId);
        UUID organisationId = getOrganisationIdFromGym(gym);

        return paymentRefundRepository.findByOrganisationIdOrderByCreatedAtDesc(organisationId)
                .stream()
                .map(this::toRefundResponse)
                .collect(Collectors.toList());
    }

    /**
     * Get a specific refund.
     */
    @Transactional(readOnly = true)
    public RefundResponse getRefund(UUID gymId, UUID refundId) {
        GymPaymentAccount gym = getGym(gymId);
        UUID organisationId = getOrganisationIdFromGym(gym);

        PaymentRefund refund = paymentRefundRepository.findById(refundId)
                .orElseThrow(() -> new DomainException("REFUND_NOT_FOUND",
                        "Refund not found: " + refundId));

        if (!organisationId.equals(refund.getOrganisationId())) {
            throw new DomainException("REFUND_ACCESS_DENIED",
                    "Access denied to refund: " + refundId);
        }

        return toRefundResponse(refund);
    }

    // ==================== Helper methods ====================

    private OrganisationBillingInfoProvider.BillingInfo getOrganisation(UUID organisationId) {
        return organisationBillingInfoProvider.findBillingInfo(organisationId)
                .orElseThrow(() -> new DomainException("ORGANISATION_NOT_FOUND",
                        "Organisation not found: " + organisationId));
    }

    private GymPaymentAccount getGym(UUID gymId) {
        return gymAccounts.findById(gymId)
                .orElseThrow(() -> new DomainException("GYM_NOT_FOUND", "Gym not found: " + gymId));
    }

    private UUID getOrganisationIdFromGym(GymPaymentAccount gym) {
        if (gym.getOrganisationId() == null) {
            throw new DomainException("GYM_NO_ORGANISATION", "Gym is not associated with an organisation");
        }
        return gym.getOrganisationId();
    }

    private Subscription getSubscriptionByOrganisationId(UUID organisationId) {
        return subscriptionRepository.findByOrganisationId(organisationId)
                .orElseThrow(() -> new DomainException("SUBSCRIPTION_NOT_FOUND",
                        "No subscription found for organisation: " + organisationId));
    }

    private void validateStripeConfigured() {
        if (!stripeConfig.isConfigured()) {
            throw new DomainException("STRIPE_NOT_CONFIGURED",
                    "Payment processing is not configured. Please contact support.");
        }
    }

    private com.gymmate.billing.internal.domain.PaymentMethod savePaymentMethod(UUID organisationId, UUID gymId,
            com.stripe.model.PaymentMethod stripePaymentMethod, boolean isDefault) {
        com.stripe.model.PaymentMethod.Card card = stripePaymentMethod.getCard();

        com.gymmate.billing.internal.domain.PaymentMethod method = com.gymmate.billing.internal.domain.PaymentMethod.builder()
                .ownerType(PaymentMethodOwnerType.ORGANISATION)
                .ownerId(organisationId)
                .organisationId(organisationId)
                .gymId(gymId)
                .provider("stripe")
                .providerPaymentMethodId(stripePaymentMethod.getId())
                .methodType(PaymentMethodType.CARD)
                .cardBrand(card != null ? card.getBrand() : null)
                .cardLastFour(card != null ? card.getLast4() : null)
                .cardExpiresMonth(card != null && card.getExpMonth() != null ? card.getExpMonth().intValue() : null)
                .cardExpiresYear(card != null && card.getExpYear() != null ? card.getExpYear().intValue() : null)
                .isDefault(isDefault)
                .build();

        return paymentMethodRepository.save(method);
    }

    private GymInvoice saveInvoiceFromStripeForOrganisation(UUID organisationId, Invoice stripeInvoice) {
        return invoiceRepository.findByStripeInvoiceId(stripeInvoice.getId())
                .orElseGet(() -> {
                    GymInvoice invoice = GymInvoice.builder()
                            .organisationId(organisationId)
                            .stripeInvoiceId(stripeInvoice.getId())
                            .invoiceNumber(stripeInvoice.getNumber())
                            .amount(BigDecimal.valueOf(stripeInvoice.getAmountDue())
                                    .divide(BigDecimal.valueOf(100), 2, java.math.RoundingMode.HALF_UP))
                            .currency(stripeInvoice.getCurrency().toUpperCase())
                            .status(InvoiceStatus.fromStripeStatus(stripeInvoice.getStatus()))
                            .description(stripeInvoice.getDescription())
                            .periodStart(stripeInvoice.getPeriodStart() != null
                                    ? utilityService.secondsToLocalDateTime(stripeInvoice.getPeriodStart())
                                    : null)
                            .periodEnd(stripeInvoice.getPeriodEnd() != null
                                    ? utilityService.secondsToLocalDateTime(stripeInvoice.getPeriodEnd())
                                    : null)
                            .dueDate(stripeInvoice.getDueDate() != null
                                    ? utilityService.secondsToLocalDateTime(stripeInvoice.getDueDate())
                                    : null)
                            .paidAt(stripeInvoice.getStatusTransitions() != null &&
                                    stripeInvoice.getStatusTransitions().getPaidAt() != null
                                            ? utilityService.secondsToLocalDateTime(
                                                    stripeInvoice.getStatusTransitions().getPaidAt())
                                            : null)
                            .invoicePdfUrl(stripeInvoice.getInvoicePdf())
                            .hostedInvoiceUrl(stripeInvoice.getHostedInvoiceUrl())
                            .build();

                    return invoiceRepository.save(invoice);
                });
    }

    private PaymentMethodResponse toPaymentMethodResponse(com.gymmate.billing.internal.domain.PaymentMethod method) {
        return new PaymentMethodResponse(
                method.getId(),
                method.getMethodType() != null ? method.getMethodType().name() : null,
                method.getCardBrand(),
                method.getLastFour(),
                method.getExpiryMonth(),
                method.getExpiryYear(),
                method.getIsDefault());
    }

    private InvoiceResponse toInvoiceResponse(GymInvoice invoice) {
        return new InvoiceResponse(
                invoice.getId(),
                invoice.getInvoiceNumber(),
                invoice.getAmount(),
                invoice.getCurrency(),
                invoice.getStatus().name(),
                invoice.getDescription(),
                invoice.getPeriodStart(),
                invoice.getPeriodEnd(),
                invoice.getDueDate(),
                invoice.getPaidAt(),
                invoice.getInvoicePdfUrl(),
                invoice.getHostedInvoiceUrl(),
                invoice.getCreatedAt());
    }

    private RefundResponse toRefundResponse(PaymentRefund refund) {
        return new RefundResponse(
                refund.getStripeRefundId(),
                refund.getStripePaymentIntentId(),
                refund.getAmount(),
                refund.getCurrency(),
                refund.getStatus().name(),
                refund.getReason(),
                refund.getStripeCreatedAt());
    }
}
