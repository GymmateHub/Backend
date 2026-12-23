package com.gymmate;

import com.gymmate.configuration.internal.application.MessageTemplateConfigService;
import com.gymmate.configuration.internal.application.port.MessageTemplateConfigRepository;
import com.gymmate.configuration.internal.domain.MessageTemplateChannel;
import com.gymmate.configuration.internal.domain.MessageTemplateConfig;
import com.gymmate.identity.api.IdentityApi;
import com.gymmate.identity.api.dto.MemberProfile;
import com.gymmate.identity.internal.application.JwtService;
import com.gymmate.identity.internal.application.RateLimitingService;
import com.gymmate.identity.internal.application.port.TokenBlacklistRepository;
import com.gymmate.identity.internal.domain.User;
import com.gymmate.membership.internal.application.port.MemberMembershipRepository;
import com.gymmate.membership.internal.domain.MemberMembership;
import com.gymmate.membership.internal.infrastructure.web.MemberMembershipAccess;
import com.gymmate.organisation.api.OrganisationApi;
import com.gymmate.scheduling.internal.infrastructure.web.BookingAccess;
import com.gymmate.scheduling.internal.application.port.ClassBookingRepository;
import com.gymmate.shared.constants.MemberStatus;
import com.gymmate.shared.constants.UserRole;
import com.gymmate.shared.constants.UserStatus;
import com.gymmate.shared.exception.DomainException;
import com.gymmate.shared.multitenancy.GymOwnershipChecker;
import com.gymmate.shared.multitenancy.TenantFilter;
import com.gymmate.shared.security.TenantAwareUserDetails;
import com.gymmate.shared.security.audit.SecurityAuditService;
import com.gymmate.whitelabel.internal.application.WhitelabelEncryptionService;
import com.gymmate.whitelabel.internal.domain.SmtpSecurity;
import com.gymmate.whitelabel.internal.infrastructure.integration.DynamicMailSenderFactory;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SecurityRemediationUnitTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void jwtService_separatesAccessAndRefreshTokenTypes() {
        TokenBlacklistRepository blacklist = mock(TokenBlacklistRepository.class);
        when(blacklist.existsByToken(anyString())).thenReturn(false);

        JwtService jwtService = new JwtService(blacklist);
        ReflectionTestUtils.setField(jwtService, "jwtSecret",
                "dGVzdC1zZWNyZXQta2V5LXdpdGgtYXQtbGVhc3QtMzItYnl0ZXMtbG9uZy0xMjM0NTY=");
        ReflectionTestUtils.setField(jwtService, "jwtExpiration", 60_000L);
        ReflectionTestUtils.setField(jwtService, "refreshExpiration", 300_000L);

        User user = User.builder()
                .email("user@example.com")
                .role(UserRole.MEMBER)
                .status(UserStatus.ACTIVE)
                .emailVerified(true)
                .build();
        user.setId(UUID.randomUUID());
        user.setOrganisationId(UUID.randomUUID());

        String accessToken = jwtService.generateToken(user, UUID.randomUUID());
        String refreshToken = jwtService.generateRefreshToken(user);

        assertThat(jwtService.validateAccessToken(accessToken)).isTrue();
        assertThat(jwtService.validateAccessToken(refreshToken)).isFalse();
        assertThat(jwtService.validateRefreshToken(refreshToken)).isTrue();
        assertThat(jwtService.validateRefreshToken(accessToken)).isFalse();
    }

    @Test
    void tenantFilter_rejectsCrossTenantXGymIdHeader() throws Exception {
        UUID orgA = UUID.randomUUID();
        UUID foreignGym = UUID.randomUUID();
        TenantAwareUserDetails principal = new TenantAwareUserDetails(
                UUID.randomUUID(), orgA, null, "owner@orga.com", "pw", "GYM_OWNER",
                true, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));

        GymOwnershipChecker checker = (gymId, orgId) -> false;
        @SuppressWarnings("unchecked")
        ObjectProvider<GymOwnershipChecker> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(checker);

        TenantFilter filter = new TenantFilter(new JsonMapper(), mock(SecurityAuditService.class), provider);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/members");
        request.addHeader("X-Gym-Id", foreignGym.toString());
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        verifyNoInteractions(chain);
    }

    @Test
    void membershipAndBookingAccess_blockCrossMemberIdorForSelfService() {
        UUID orgId = UUID.randomUUID();
        UUID gymId = UUID.randomUUID();
        UUID userAId = UUID.randomUUID();
        UUID memberAId = UUID.randomUUID();
        UUID memberBId = UUID.randomUUID();
        UUID membershipBId = UUID.randomUUID();

        TenantAwareUserDetails memberAPrincipal = new TenantAwareUserDetails(
                userAId, orgId, gymId, "a@test.com", "pw", "MEMBER",
                true, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(memberAPrincipal, null, memberAPrincipal.getAuthorities()));

        IdentityApi identityApi = mock(IdentityApi.class);
        when(identityApi.getMemberByUserId(userAId)).thenReturn(
                new MemberProfile(memberAId, userAId, orgId, gymId, MemberStatus.ACTIVE, true, true, null, null));

        MemberMembershipRepository membershipRepo = mock(MemberMembershipRepository.class);
        MemberMembership membershipB = MemberMembership.builder().memberId(memberBId).build();
        when(membershipRepo.findById(membershipBId)).thenReturn(Optional.of(membershipB));

        MemberMembershipAccess membershipAccess = new MemberMembershipAccess(
                identityApi, mock(OrganisationApi.class), membershipRepo);
        assertThat(membershipAccess.canViewMember(memberAId)).isTrue();
        assertThat(membershipAccess.canViewMember(memberBId)).isFalse();
        assertThat(membershipAccess.canManageMembership(membershipBId)).isFalse();

        BookingAccess bookingAccess = new BookingAccess(
                identityApi, mock(OrganisationApi.class), mock(ClassBookingRepository.class),
                mock(com.gymmate.scheduling.internal.application.port.ClassScheduleRepository.class));
        assertThat(bookingAccess.canAccessMember(memberAId)).isTrue();
        assertThat(bookingAccess.canAccessMember(memberBId)).isFalse();
    }

    @Test
    void dynamicMailSenderFactory_blocksSsrfTargetsAndDisallowedPorts() {
        DynamicMailSenderFactory factory = new DynamicMailSenderFactory(new WhitelabelEncryptionService("TestSecretKey123!"));

        assertThatThrownBy(() -> factory.testSmtpConnection(
                "127.0.0.1", 587, "u", "p", SmtpSecurity.STARTTLS, "a@b.com", "c@d.com"))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> factory.testSmtpConnection(
                "169.254.169.254", 587, "u", "p", SmtpSecurity.STARTTLS, "a@b.com", "c@d.com"))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> factory.testSmtpConnection(
                "smtp.gmail.com", 6379, "u", "p", SmtpSecurity.STARTTLS, "a@b.com", "c@d.com"))
                .isInstanceOf(DomainException.class);
    }

    @Test
    void messageTemplateService_escapesInterpolatedHtmlAndStripsScripts() {
        MessageTemplateConfigRepository repo = mock(MessageTemplateConfigRepository.class);
        UUID orgId = UUID.randomUUID();
        MessageTemplateConfig custom = MessageTemplateConfig.builder()
                .templateKey("EMAIL_WELCOME")
                .channel(MessageTemplateChannel.EMAIL)
                .organisationId(orgId)
                .subjectOrTitle("Welcome\r\nBcc: evil@attacker.com")
                .bodyTemplate("<p>Hi {{firstName}}</p><script>alert(1)</script><img src=x onerror=alert(2)>")
                .bodyCustomised(true)
                .build();
        when(repo.findByTemplateKeyAndOrganisationId("EMAIL_WELCOME", orgId)).thenReturn(Optional.of(custom));

        MessageTemplateConfigService service = new MessageTemplateConfigService(repo);
        var rendered = service.renderEmail("EMAIL_WELCOME", orgId, Map.of("firstName", "<script>xss</script>"));

        assertThat(rendered.subject()).doesNotContain("\r").doesNotContain("\n");
        assertThat(rendered.htmlBody()).doesNotContain("<script>").doesNotContain("onerror=");
        assertThat(rendered.htmlBody()).contains("&lt;script&gt;xss&lt;/script&gt;");
    }

    @Test
    void rateLimitingService_usesRealAuthRouteLimits() {
        RateLimitingService service = new RateLimitingService(mock(StringRedisTemplate.class));
        assertThat(service.getLimitForEndpoint("/api/auth/login")).isEqualTo(20);
        assertThat(service.getLimitForEndpoint("/api/auth/password-reset/request")).isEqualTo(10);
        assertThat(service.getLimitForEndpoint("/api/auth/register/verify-otp")).isEqualTo(15);
        assertThat(service.getLimitForEndpoint("/api/auth/register/join-code")).isEqualTo(30);
    }
}
