package com.gymmate.billing.internal.application.dto;

import com.gymmate.organisation.api.dto.OrganisationDetails;

/** @param subscription null when the organisation has none */
public record AdminOrganisationResponse(OrganisationDetails details, SubscriptionResponse subscription) {
}
