package com.gymmate.billing.internal.application.port;

import com.gymmate.billing.internal.domain.Subscription;

/** Outbound port: tells the organisation which plan it is on, so its limits follow the subscription. */
public interface OrganisationPlanPort {

    void apply(Subscription subscription);
}
