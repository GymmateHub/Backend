package com.gymmate.organisation.api.event;

import com.gymmate.shared.multitenancy.TenantAwareEvent;
import com.gymmate.shared.multitenancy.TenantIdentity;

import java.util.UUID;

/** An owner put their gyms in the public directory, or took them out. */
public record DirectoryListingChangedEvent(UUID organisationId, boolean listed) implements TenantAwareEvent {

    @Override
    public TenantIdentity getTenantIdentity() {
        return new TenantIdentity(organisationId, null, null);
    }
}
