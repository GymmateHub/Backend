package com.gymmate.membership.internal.infrastructure.web;

import com.gymmate.identity.api.IdentityApi;
import com.gymmate.identity.api.dto.MemberProfile;
import com.gymmate.membership.internal.application.port.MemberMembershipRepository;
import com.gymmate.membership.internal.domain.MemberMembership;
import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.shared.exception.ResourceNotFoundException;
import com.gymmate.shared.multitenancy.TenantContext;
import com.gymmate.shared.security.Permission;
import com.gymmate.shared.security.TenantAwareUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * Enforces member-level ownership and tenant scoping for {@code self:service} callers
 * on membership and member-payment endpoints.
 */
@Component("membershipAccess")
@RequiredArgsConstructor
public class MemberMembershipAccess {

    private final IdentityApi identityApi;
    private final OrganisationApi organisationApi;
    private final MemberMembershipRepository membershipRepository;

    public boolean canViewMember(UUID memberId) {
        return canAccessMemberWith(memberId, Permission.MEMBERS_VIEW);
    }

    public boolean canManageMember(UUID memberId) {
        return canAccessMemberWith(memberId, Permission.MEMBERS_MANAGE);
    }

    public boolean canViewMembership(UUID membershipId) {
        return membershipRepository.findById(membershipId)
                .map(MemberMembership::getMemberId)
                .map(this::canViewMember)
                .orElse(true);
    }

    public boolean canManageMembership(UUID membershipId) {
        return membershipRepository.findById(membershipId)
                .map(MemberMembership::getMemberId)
                .map(this::canManageMember)
                .orElse(true);
    }

    public boolean canAccessGym(UUID gymId) {
        if (gymId == null) {
            return false;
        }
        UUID tenantId = TenantContext.getCurrentTenantId();
        if (tenantId == null) {
            return true;
        }
        return organisationApi.findGym(gymId)
                .map(gym -> tenantId.equals(gym.organisationId()))
                .orElse(true);
    }

    private boolean canAccessMemberWith(UUID memberId, Permission managementPermission) {
        Optional<TenantAwareUserDetails> caller = caller();
        if (caller.isEmpty() || memberId == null) {
            return false;
        }
        if (has(caller.get(), managementPermission) || has(caller.get(), Permission.MEMBERS_MANAGE)) {
            UUID tenantId = TenantContext.getCurrentTenantId();
            if (tenantId == null) {
                return true;
            }
            return identityApi.findMember(memberId)
                    .map(m -> tenantId.equals(m.organisationId()))
                    .orElse(true);
        }
        return has(caller.get(), Permission.SELF_SERVICE)
                && memberId.equals(ownMemberId(caller.get().getUserId()));
    }

    private UUID ownMemberId(UUID userId) {
        try {
            return identityApi.getMemberByUserId(userId).id();
        } catch (ResourceNotFoundException e) {
            return null;
        }
    }

    private static boolean has(TenantAwareUserDetails user, Permission permission) {
        return user.getAuthorities().stream()
                .anyMatch(a -> permission.authority().equals(a.getAuthority()));
    }

    private static Optional<TenantAwareUserDetails> caller() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof TenantAwareUserDetails details
                ? Optional.of(details)
                : Optional.empty();
    }
}
