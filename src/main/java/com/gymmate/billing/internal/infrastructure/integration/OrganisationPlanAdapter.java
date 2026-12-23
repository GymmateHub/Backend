package com.gymmate.billing.internal.infrastructure.integration;

import com.gymmate.billing.internal.application.port.OrganisationPlanPort;
import com.gymmate.billing.internal.domain.Subscription;
import com.gymmate.billing.internal.domain.SubscriptionTier;
import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.organisation.api.dto.OrganisationPlan;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Locale;

/** Copies a subscription's tier limits onto its organisation, which is where they are enforced. */
@Component
@RequiredArgsConstructor
class OrganisationPlanAdapter implements OrganisationPlanPort {

    private final OrganisationApi organisationApi;

    @Override
    public void apply(Subscription subscription) {
        SubscriptionTier tier = subscription.getTier();
        boolean renewedByStripe = subscription.getStripeSubscriptionId() != null;
        organisationApi.applyPlan(subscription.getOrganisationId(), new OrganisationPlan(
                tier.getName(),
                subscription.getStatus().name().toLowerCase(Locale.ROOT),
                renewedByStripe ? null : subscription.getCurrentPeriodEnd(),
                tier.getMaxLocations(),
                tier.getMaxMembers(),
                tier.getMaxStaff()));
    }
}
