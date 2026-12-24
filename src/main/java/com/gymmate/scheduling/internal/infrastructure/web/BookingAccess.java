package com.gymmate.scheduling.internal.infrastructure.web;

import com.gymmate.identity.api.IdentityApi;
import com.gymmate.identity.api.dto.TrainerSummary;
import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.scheduling.internal.application.port.ClassBookingRepository;
import com.gymmate.scheduling.internal.application.port.ClassScheduleRepository;
import com.gymmate.scheduling.internal.domain.ClassBooking;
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
 * Enforces member ownership and tenant scoping for {@code self:service} callers on class booking
 * endpoints, and that a trainer ({@code classes:teach}) changes only their own sessions' bookings.
 */
@Component("bookingAccess")
@RequiredArgsConstructor
public class BookingAccess {

    private final IdentityApi identityApi;
    private final OrganisationApi organisationApi;
    private final ClassBookingRepository bookingRepository;
    private final ClassScheduleRepository scheduleRepository;

    public boolean canAccessMember(UUID memberId) {
        Optional<TenantAwareUserDetails> caller = caller();
        if (caller.isEmpty() || memberId == null) {
            return false;
        }
        if (has(caller.get(), Permission.BOOKINGS_MANAGE) || has(caller.get(), Permission.CLASSES_TEACH)) {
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

    public boolean canAccessBooking(UUID bookingId) {
        return bookingRepository.findById(bookingId)
                .map(ClassBooking::getMemberId)
                .map(this::canAccessMember)
                .orElse(true);
    }

    /** The caller is the trainer of this session. */
    public boolean teachesSession(UUID scheduleId) {
        if (scheduleId == null) {
            return false;
        }
        return caller()
                .filter(user -> has(user, Permission.CLASSES_TEACH))
                .flatMap(user -> identityApi.findTrainerByUserId(user.getUserId()))
                .filter(TrainerSummary::active)
                .flatMap(trainer -> scheduleRepository.findById(scheduleId)
                        .filter(session -> trainer.id().equals(session.getTrainerId())))
                .isPresent();
    }

    public boolean teachesBooking(UUID bookingId) {
        return bookingRepository.findById(bookingId)
                .map(ClassBooking::getClassScheduleId)
                .map(this::teachesSession)
                .orElse(false);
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

    /** The caller runs classes for the gym, rather than booking for themselves. */
    public boolean callerIsStaff() {
        return caller()
                .filter(user -> has(user, Permission.BOOKINGS_MANAGE) || has(user, Permission.CLASSES_TEACH))
                .isPresent();
    }

    /** The caller's own member profile; empty for staff, who have no {@code self:service}. */
    public Optional<UUID> callerMemberId() {
        return caller()
                .filter(user -> has(user, Permission.SELF_SERVICE))
                .map(user -> ownMemberId(user.getUserId()));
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
